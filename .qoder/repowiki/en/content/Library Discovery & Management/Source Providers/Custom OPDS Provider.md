# Custom OPDS Provider

<cite>
**Referenced Files in This Document**
- [OpdsSetupClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt)
- [OpdsCatalogClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt)
- [OpdsParser.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsParser.kt)
- [OpdsFileSource.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsFileSource.kt)
- [StarterCatalog.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/StarterCatalog.kt)
- [0015-custom-server.md](file://docs/adr/0015-custom-server.md)
- [SERVER_CAPABILITIES.md](file://docs/SERVER_CAPABILITIES.md)
- [OpdsSetupClientTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClientTest.kt)
- [OpdsFileSourceTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/data/opds/OpdsFileSourceTest.kt)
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

The Custom provider lets Liseur connect to an OPDS 1.x catalog when the server has no dedicated client: Calibre's content server, COPS, Kavita, Grimmory in OPDS mode, or a static feed on a network store. It is not a catalogue for one product; it is a client for any server that answers the configured root with an Atom `<feed>`.

A Custom connection can hold two independent addresses:

| Field | Purpose |
|---|---|
| OPDS catalog address | A rooted document from which navigation feeds are walked |
| KOReader sync address | An optional position-sync endpoint, completely separate from the catalog |

Either may be absent. A reader may have only a browse catalog, only a sync server, or both. The walk finds books without being told where they live, so it can work against a catalog whose layout was never written into the app.

## Project Structure

Custom support lives under the OPDS package alongside the existing calibre-web and generic parsers. `OpdsSetupClient` validates a connection, `OpdsCatalogClient` walks the catalog, `OpdsParser` reads the feed, and `OpdsFileSource` decides how the book's acquisition link is fetched.

```mermaid
graph TB
    Setup["OpdsSetupClient"]
    Catalog["OpdsCatalogClient"]
    Parser["OpdsParser"]
    FileSource["OpdsFileSource"]
    Transport["OpdsHttp / OpdsScope"]
    Server["OPDS Server"]

    Setup --> Transport
    Setup --> Parser
    Catalog --> Transport
    Catalog --> Parser
    Catalog --> FileSource
    FileSource --> Transport
    Transport --> Server
    Parser --> Server
```

**Diagram sources**
- [OpdsSetupClient.kt:1-20](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L1-L20)
- [OpdsCatalogClient.kt:1-20](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L1-L20)
- [OpdsParser.kt:1-20](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsParser.kt#L1-L20)
- [OpdsFileSource.kt:1-20](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsFileSource.kt#L1-L20)

**Section sources**
- [0015-custom-server.md:1-35](file://docs/adr/0015-custom-server.md#L1-L35)
- [SERVER_CAPABILITIES.md:200-250](file://docs/SERVER_CAPABILITIES.md#L200-L250)

## Core Components

### `OpdsSetupClient`: catalog validation and credential scope

The setup client performs the real identity check: fetch the URL as given, then try the opposite trailing slash form, and require that the result parses as an Atom feed. A successful HTML sign-in page cannot become a connected catalog.

Key behaviours:

- The stored base URL is the URL that answered, including its final path spelling. Redirects do not overwrite the caller-supplied origin, except at setup where a signed redirect is still safe.
- `connect()` prefers HTTPS first even when HTTP is permitted, but only after the HTTPS request produced nothing at all. That avoids quietly resending an authentication request in plain text because the secure port was briefly unavailable.
- For `Anonymous` credentials, the same HTTPS-first retry logic applies without risking a credential leak.
- A refusal that arrives before any credential is sent means "sign in is required", while a refusal after Basic fields were provided means "credentials were refused".
- The client records the response's own host for display, falling back to the hostname when the feed named itself empty.

```mermaid
flowchart TD
    Start(["connect(rawUrl, credentials)"])
    Normalize["Normalise base with query and trailing slash preserved"]
    ProbeHttps["Probe HTTPS form as typed"]
    Both{"Both spellings failed<br/>and cause allows retry?"}
    ProbeHttp["Probe http:// form once"]
    Parse["Parse Atom feed"]
    Store["Return capabilities<br/>with answer URL"]
    Deny(["SetupFailure or SignInRequired"])

    Start --> Normalize
    Normalize --> ProbeHttps
    ProbeHttps --> Both
    Both -->|No and parsed| Store
    Both -->|No and rejected| Deny
    Both -->|Yes| ProbeHttp
    ProbeHttp --> Parse
    Parse --> Store
    Parse --> Deny
```

**Diagram sources**
- [OpdsSetupClient.kt:33-72](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L33-L72)
- [OpdsSetupClient.kt:101-170](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L101-L170)

**Section sources**
- [OpdsSetupClient.kt:33-212](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L33-L212)
- [OpdsSetupClientTest.kt:45-160](file://app/src/test/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClientTest.kt#L45-L160)

### `OpdsCatalogClient`: bounded breadth-first walk

The catalog client starts at the resolved root and explores shelves by queue order. Depth-zero holds the response already read, so depth counts how many additional navigations occur after the root. At depth 4 the walk stops descending further; each level may still follow pagination within the budget.

| Bound | Value | Effect |
|---|---:|---|
| Visited set | URL strings | Prevents revisiting the same page during one refresh |
| Depth limit | 4 | Allows root, shelf, sub-shelf and that level's pages |
| Request budget | 400 | Stops enqueueing new navigation once spent |
| Queue ordering | Breadth-first | Shelves near the root fill the library before deep paths |

When any bound stops exploration, the walk reports `complete = false` instead of pruning what it has already collected. That value prevents the library from treating unfinished work as evidence that remaining entries were deleted.

Only navigation links that pass the configured origin test are enqueued. A refused federated link is skipped, `complete` becomes `false`, and the rest of the walk continues. Its children are therefore not treated as missing items.

```mermaid
flowchart TD
    Root(["Browse section / All books"])
    CheckBudget{"Request < 400?"}
    Dequeue["Dequeue Step(url, depth)"]
    Fetch["Fetch and parse feed"]
    ReportBooks["Emit parsed RemoteBook list"]
    EnqueueNext["Enqueue next page<br/>at same depth"]
    NextDepth{"depth < 4?"}
    EnqueueNav["Enqueue navigation<br/>depth + 1"]
    SkipRefused["Skip link<br/>mark incomplete"]
    Done{"Queue empty<br/>budget exhausted"}
    Result(["CatalogWalk(complete)"])

    Root --> CheckBudget
    CheckBudget -->|No| Result
    CheckBudget -->|Yes| Dequeue
    Dequeue --> Fetch
    Fetch --> ReportBooks
    ReportBooks --> EnqueueNext
    EnqueueNext --> NextDepth
    NextDepth -->|No| CheckBudget
    NextDepth -->|Yes| EnqueueNav
    EnqueueNav --> SkipRefused
    SkipRefused --> CheckBudget
    Done --> Result
```

**Diagram sources**
- [OpdsCatalogClient.kt:63-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L63-L200)
- [OpdsCatalogClient.kt:200-240](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L200-L240)

**Section sources**
- [OpdsCatalogClient.kt:1-180](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L1-L180)
- [OpdsCatalogClient.kt:200-240](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L200-L240)

### `OpdsParser`: strict Atom parsing and metadata harvest

The parser reads only XML text. It refuses any document type declaration in the prolog and disables external entity loading and DTD expansion. This protects against SSRF-style payloads such as `file:///` or private-network URLs hidden behind a remote feed.

Parsing also requires the root element name to be `feed`. A well-formed HTML login page is often a valid XML document, but it must be rejected before it can masquerade as an empty catalog.

Metadata harvested per entry includes:

| Element | Harvesting behaviour |
|---|---|
| Summary or content | Used as description when available |
| Publisher | Stored when present |
| Date | Stored when present |
| Language | Stored when present |
| Categories / subjects | Converted to tag-like identifiers |
| Identifiers | Mapped from `dc:identifier` or comparable fields |
| Series | Parsed opportunistically from `SERIES: Name [n]` |

The series rule is deliberately narrow: it matches an identifier beginning with `SERIES:` followed by a colon-separated name and an optional bracketed numeric index. Because no standard field covers this, the match is tolerant of extra characters but requires the prefix rather than scanning arbitrary summary text.

Entry-deduplication relies on stable characteristics rather than a single opaque id: the work number, title, author, and cover file. Duplicate Gutenberg EPUB and illustrated editions therefore collapse into one publication instead of duplicating every title.

**Section sources**
- [OpdsParser.kt:240-460](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsParser.kt#L240-L460)
- [OpdsParser.kt:460-600](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsParser.kt#L460-L600)

### `OpdsFileSource`: ownership-qualified download origin test

Every downloaded book carries `url = custom:{fingerprint}:{entry-id}`. The fingerprint is derived from the OPDS catalog's canonical origin plus path, including its query parameters; two shelves of one server have different fingerprints and therefore different namespaces. Two unrelated servers issuing identical entry IDs remain entirely separate.

At download time, `OpdsFileSource`:

1. Re-resolves the stored absolute acquisition HREF against the saved catalog root.
2. Re-evaluates the original request through `OpdsScope.of(base).mayFetch(url)`.
3. Skips storage when the destination is outside the allowed scope.
4. Sends the `Authorization` header only if the target hosts the catalog's signed identity.

Federated downloads still proceed: an open-access copy hosted elsewhere is fetched without the reader's catalog password.

```mermaid
classDiagram
    class OpdsFileSource {
        +validateOpdsEpub : Boolean
        +downloadRequest(server, credentials, book) Request.Builder?
        +downloadHttp() RemoteHttp
    }

    class ScopedRedirects {
        +intercept(chain) Response
    }

    class OpdsScope {
        +root : HttpUrl
        +mayFetch(url) Boolean
        +signs(url) Boolean
    }

    class RemoteServer {
        +baseUrl : String
        +kind : ServerKind.CUSTOM
    }

    class Book {
        +downloadHref : String?
        +url : String
        +remoteUuid : String
    }

    OpdsFileSource --> OpdsScope : "re-tests origin"
    OpdsFileSource --> Book : "reads persisted link"
    OpdsFileSource --> RemoteServer : "derives catalog origin"
    ScopedRedirects --> OpdsScope : "follows hop-by-hop policy"
```

**Diagram sources**
- [OpdsFileSource.kt:19-83](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsFileSource.kt#L19-L83)

**Section sources**
- [OpdsFileSource.kt:1-83](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsFileSource.kt#L1-L83)
- [OpdsFileSourceTest.kt:20-165](file://app/src/test/kotlin/com/chmouel/liseur/data/opds/OpdsFileSourceTest.kt#L20-L165)

## Architecture Overview

```mermaid
sequenceDiagram
    participant User as "User Interface"
    participant Setup as "OpdsSetupClient"
    participant Catalog as "OpdsCatalogClient"
    participant Parser as "OpdsParser"
    participant Scope as "OpdsScope"
    participant Transport as "OpdsHttp"
    participant Source as "OpdsFileSource"

    User->>Setup: connect(root, credentials, allowHttp)
    Setup->>Transport: GET root with disabled automatic redirects
    Transport-->>Setup: Answer URL + feed
    Setup->>Parser: ParseAtom(feed)
    Parser-->>Setup: ServerCapabilities(answerUrl)

    User->>Catalog: allBooks(baseUrl, credentials)
    Catalog->>Transport: GET depth-0 navigation
    Transport->>Parser: ParseAtom(feed)
    Parser-->>Catalog: Books + navigation
    Catalog->>Scope: mayFetch(candidate)
    Scope-->>Catalog: true/false
    Catalog-->>User: BrowseListing or CatalogWalk

    User->>Source: downloadRequest(server, credentials, book)
    Source->>Scope: mayFetch(resolved download url)
    Source-->>User: Signed or unsigned Request
```

**Diagram sources**
- [OpdsSetupClient.kt:33-170](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L33-L170)
- [OpdsCatalogClient.kt:63-200](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L63-L200)
- [OpdsFileSource.kt:24-83](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsFileSource.kt#L24-L83)

## Detailed Component Analysis

### Authentication and Sign-In Handling

Custom supports either no credential or OPDS Basic authentication. A blank username/password is intentionally `Anonymous`, not `null`. Missing credentials mean a lost stored secret; anonymous credentials mean "no credential was offered".

During setup:

| Condition | Result |
|---|---|
| Feed parses as `<feed>` | Success with answer URL |
| 200 with non-`<feed>` XML | Wrong server |
| 401 or 403 before signing | Sign-in required or bad credentials |
| Redirect to another signed origin | Refused when credentials are supplied |
| Redirect to unknown origin | Refused for authenticated setup |
| Nothing reachable over HTTPS with HTTP allowed | One HTTP probe only |

The trailing-slash retry treats `…/opds` and `…/opds/` as two distinct resources. Project Gutenberg publishes them inconsistently across routes, and sending the user's chosen form exactly once — with a second attempt only when the first is a genuine refusal — keeps failures fast.

**Section sources**
- [OpdsSetupClient.kt:33-212](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L33-L212)
- [OpdsSetupClientTest.kt:65-210](file://app/src/test/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClientTest.kt#L65-L210)

### Navigation-feed walking rules

The walker accepts a catalog root and follows every `subsection`, collection, sort, featured, recommended, crawlable, or facet link until it reaches leaves or exhausts its bounds. Pagination is not a deeper level: `next` stays at the same depth.

| Rule | Consequence |
|---|---|
| Breadth-first | Early shallow pages populate the library before expensive deep sections |
| Visited set | Repeated navigation does not duplicate requests |
| Depth ≤ 4 | Four levels above the fetched document are possible |
| Budget 400 | Total OPDS fetches, including per-book feeds, are capped |
| Incomplete walk | Reported as `complete = false`; nothing is pruned |

Gutenberg-style listings may point at a one-book feed rather than listing the entry inline. Those single-book feeds are expanded inline while walking a browsed section, up to the remaining budget, using a limited parallelism gate. Failure to expand one keeps the folder visible instead of hiding it, so the reader sees a legible missing item rather than a silently reduced shelf.

**Section sources**
- [OpdsCatalogClient.kt:63-240](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L63-L240)
- [0015-custom-server.md:215-270](file://docs/adr/0015-custom-server.md#L215-L270)

### Acquisition type selection

Liseur will download only formats Readium can open and DRM-free versions of those formats.

| Supported acquisition type | Downloaded? |
|---|---|
| `application/epub+zip` | Yes |
| `application/x-kobo-epub+zip` | Yes |
| `application/kepub+zip` | Yes |
| Explicit no-type link holding an EPUB ZIP | Yes |
| `buy` | No |
| `borrow` | No |
| `sample` | No |
| `subscribe` | No |
| PDF, CBZ, audiobook, Kindle format | No |
| LCP, ADEPT, or DRM-hinted EPUB | No |

The default acquisition relation is preferred, followed by an explicit open-access variant. If the default is unreachable, an earlier fetchable format becomes the fallback. When no format satisfies these rules, the entry remains listed without a usable download. Dropping it would make a visible entry disappear and leave the reader searching for something the server does offer.

```mermaid
flowchart TD
    Format["Acquisition media type"]
    Epub{"EPUB family<br/>or explicit no type?"}
    Drm{"DRM hint present?"}
    UseIt["Use as download format"]
    Buy{"buy, borrow,<br/>sample, subscribe?"}
    Other{"Non-EPUB format"}
    ListOnly["List entry without download"]

    Format --> Epub
    Epub -->|Yes| Drm
    Drm -->|No| UseIt
    Drm -->|Yes| ListOnly
    Epub -->|No| Buy
    Buy -->|Yes| ListOnly
    Buy -->|No| Other
    Other --> ListOnly
```

**Diagram sources**
- [OpdsParser.kt:270-330](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsParser.kt#L270-L330)
- [SERVER_CAPABILITIES.md:225-240](file://docs/SERVER_CAPABILITIES.md#L225-L240)

**Section sources**
- [OpdsParser.kt:270-330](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsParser.kt#L270-L330)

### Identity ownership model

A book's database URL is structured as three namespace layers:

| Segment | Meaning |
|---|---|
| `custom` | Connection kind |
| Fingerprint | Six-byte digest of the catalog's canonical origin and query |
| Entry id | Opaque id issued by that catalog's feed |

Because the fingerprint embeds the exact originating base, `/opds/libraryA` and `/opds/libraryB` keep their books apart, and a server sharing an `entryId` with another cannot adopt a foreign book. The entry ID itself is hashed for storage and filename safety, since a server-controlled IRI could otherwise break local files.

Ownership is revalidated when a book is about to download. Even a stale `books.url` pointing at the wrong catalog cannot gain access to its new owner's credentials.

**Section sources**
- [0015-custom-server.md:38-100](file://docs/adr/0015-custom-server.md#L38-L100)
- [OpdsFileSource.kt:24-45](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsFileSource.kt#L24-L45)

### Search boundaries

Library search for a Custom connection returns no results from the server. OPDS advertises per-server OpenSearch documents that describe a query shape Liseur cannot determine by inspecting the feed. Guessing a route risks contacting an unknown parameter surface on the reader's account.

Instead, search operates locally against the walked catalog. The entire visible catalog is already loaded into the device database, so a full-text scan remains accurate without asking the server to advertise an undocumented API.

**Section sources**
- [OpdsCatalogClient.kt:220-240](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L220-L240)
- [SERVER_CAPABILITIES.md:225-240](file://docs/SERVER_CAPABILITIES.md#L225-L240)

### Error handling by failure type

| Situation | Behaviour |
|---|---|
| Malformed feed or wrong root element | Refused without losing the whole catalog |
| Non-success code from a non-root feed | Logged and reported as part of the walk, not fatal |
| Network timeout or dropped connection | Shelf skipped; `complete` set to `false` |
| Federated link outside origin | Skipped; walk continues and marks incomplete |
| HTTP downgrade redirect | Handled by `ScopedRedirects`; throws `InsecureTransport` |
| Loop or unreadable `Location` | Same insecure-transport failure, not retried |
| Link with no parseable `href` | Treated as unresolved and incomplete |
| No acquisition format | Entry listed without download |
| Expired budget | Remaining shelves are not removed as deletions |

A root failure is fatal because it is the configured connection itself. A shelf failure is informational because it is one step inside someone else's layout.

**Section sources**
- [OpdsCatalogClient.kt:120-240](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L120-L240)
- [OpdsFileSource.kt:54-83](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsFileSource.kt#L54-L83)
- [SERVER_CAPABILITIES.md:240-255](file://docs/SERVER_CAPABILITIES.md#L240-L255)

## Dependency Analysis

```mermaid
graph LR
    Setup["OpdsSetupClient"]
    Walker["OpdsCatalogClient"]
    Reader["OpdsParser"]
    Downloader["OpdsFileSource"]
    Policy["OpdsScope"]
    Transport["OpdsHttp"]
    Tests["OpdsSetupClientTest<br/>OpdsFileSourceTest"]

    Setup --> Reader
    Walker --> Reader
    Downloader --> Policy
    Walker --> Policy
    Setup --> Transport
    Walker --> Transport
    Downloader --> Transport
    Reader --> ParserRoot["Atom <feed> root"]
    Policy --> Origin["Origin and query fingerprint"]
    Tests --> Setup
    Tests --> Downloader
```

**Diagram sources**
- [OpdsSetupClient.kt:33-212](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L33-L212)
- [OpdsCatalogClient.kt:63-240](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L63-L240)
- [OpdsParser.kt:390-460](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsParser.kt#L390-L460)
- [OpdsFileSource.kt:24-83](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsFileSource.kt#L24-L83)

**Section sources**
- [0015-custom-server.md:100-215](file://docs/adr/0015-custom-server.md#L100-L215)

## Performance Considerations

The walk is intentionally finite:

- **Visited set:** Repeated navigation is recorded once per refresh.
- **Depth limit of 4:** Root, shelf, sub-shelf, and pages at that level.
- **Request budget of 400:** Covers main feeds, navigation fetches, and per-book feeds.
- **Parallel book-feeds:** A small semaphore limits Gutenberg-style single-book expansion.
- **Breadth-first scheduling:** Early shallow shelves appear faster than deep nested trees.
- **Fail-fast boundary reporting:** `complete = false` stops the UI from deleting anything beyond the reached region.
- **Per-link cost:** A single refused federated shelf cannot invalidate the rest of the library.

For a very large catalog, the walk completes early with more visible titles and an incomplete status instead of consuming hours or exhausting the device's network budget.

[No sources needed since this section summarizes already sourced behaviour]

## Troubleshooting Guide

### Connection says "Wrong server" or "This is not a feed"

The configured address returned XML or HTTP successfully, but the root element was not `<feed>`. Common causes:

- The address is a login portal that renders the sign-in page as HTML.
- The path points at a non-OPDS landing resource.
- The server serves the catalog under a nested path, and the configured address is its parent page.

Try the alternative trailing-slash spelling automatically. If both spellings produce HTML, confirm that the literal endpoint is an OPDS catalog and not a web gateway.

**Section sources**
- [OpdsSetupClient.kt:88-170](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L88-L170)
- [OpdsSetupClientTest.kt:125-135](file://app/src/test/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClientTest.kt#L125-L135)

### Account looks connected but shows only shelves

A navigation-only root can still report `canDownload = true`, because books may be reachable by walking deeper. Trigger a refresh or enter the shelves manually; the presence of navigation entries means the client expects to find publications beneath them.

**Section sources**
- [OpdsSetupClient.kt:135-155](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsSetupClient.kt#L135-L155)

### Library search finds nothing on the server

This is expected. The OPDS OpenSearch description is advertised per server and is not reliably discoverable, so Liseur searches only what has been walked into the local database. Increase the catalog walk or use the server's native discovery route.

**Section sources**
- [OpdsCatalogClient.kt:220-240](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsCatalogClient.kt#L220-L240)
- [SERVER_CAPABILITIES.md:225-240](file://docs/SERVER_CAPABILITIES.md#L225-L240)

### Entry appears but has no download button

The feed offered the entry without a DRM-free EPUB or compatible acquisition:

- Only a `buy`, `borrow`, `sample`, or `subscribe` relation exists.
- Every usable link is marked as DRM.
- The supported types are absent or replaced by PDF/CBZ/audio/Kindle formats.

The entry stays listed because dropping it hides something the server displays. Try selecting an alternate acquisition if one exists in `application/epub+zip`, `application/x-kobo-epub+zip`, or an explicit no-type link.

**Section sources**
- [OpdsParser.kt:270-330](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsParser.kt#L270-L330)
- [SERVER_CAPABILITIES.md:225-245](file://docs/SERVER_CAPABILITIES.md#L225-L245)

### Downloads fail after a redirect

The download interceptor refuses:

- Any downgrade to plain HTTP.
- A redirect toward the client's private network.
- Loops or unresolvable `Location` values.
- More than the maximum hop count.

The failure is reported as an insecure transport and is not retried automatically. Retrying the original link after the server fixes its redirect is usually enough.

**Section sources**
- [OpdsFileSource.kt:54-83](file://app/src/main/kotlin/com/chmouel/liseur/data/opds/OpdsFileSource.kt#L54-L83)
- [OpdsFileSourceTest.kt:100-165](file://app/src/test/kotlin/com/chmouel/liseur/data/opds/OpdsFileSourceTest.kt#L100-L165)

### Grimmory configuration

1. Choose **Custom**, not Grimmory as its own kind.
2. Enter the OPDS catalog root, typically `/api/v1/opds`, with the OPDS user credentials.
3. Optionally pair `/api/koreader` for position synchronization.
4. Before reconnecting or migrating, enable the OPDS service with `OPDS_SERVER_ENABLED=true`.
5. On completion, verify the connection reports an Atom `<feed>` and that no HTML sign-in page was accepted as a catalog.

If the connection succeeds but shows only navigation, trigger a refresh or select a shelf. If the server later migrates its OPDS base, update the catalog address; the saved fingerprint is tied to that exact base, not merely its hostname.

**Section sources**
- [SERVER_CAPABILITIES.md:200-215](file://docs/SERVER_CAPABILITIES.md#L200-L215)
- [0015-custom-server.md:1-20](file://docs/adr/0015-custom-server.md#L1-L20)

## Conclusion

The Custom provider converts any feed-compliant OPDS server into a browsable, downloadable Liseur catalog while preserving its federated, identity-scoped nature. Validation rejects sign-in pages by requiring a parseable `<feed>`. Navigation is bounded by visibility tracking, a four-level depth limit, and a 400-request budget, and it marks itself incomplete rather than pruning unreachable material. Downloads accept only Readium-compatible EPUB variants and strip credentials from unrelated origins, refusing unsafe redirect chains and leaving DRM and commercial relations out of auto-download decisions. Ownership survives separate servers and separate catalogs through a fingerprinted `custom:` URL space, and Grimmory is configured through the same Custom connection once its OPDS endpoint is enabled.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Grimmory configuration notes

| Setting | Recommended value |
|---|---|
| Server kind | Custom |
| OPDS address | `/api/v1/opds` |
| Sync address | `/api/koreader` (optional) |
| OPDS credentials | OPDS user name and password |
| Sync credentials | KOReader sync key, separate from the catalog |
| Service flag | `OPDS_SERVER_ENABLED=true` before reconnect or migration |

The OPDS address is a catalog root. The client finds the shelves from there and does not need a known book path. Verifying the response as an Atom feed is the cheapest way to confirm Grimmory is publishing a catalog rather than a sign-in page.

**Section sources**
- [SERVER_CAPABILITIES.md:200-215](file://docs/SERVER_CAPABILITIES.md#L200-L215)
- [0015-custom-server.md:1-20](file://docs/adr/0015-custom-server.md#L1-L20)