# KOReader Sync (kosync) Provider

<cite>
**Referenced Files in This Document**
- [0014-kosync.md](file://docs/adr/0014-kosync.md)
- [0023-position-sync-versus-whispersync.md](file://docs/adr/0023-position-sync-versus-whispersync.md)
- [KosyncClient.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncClient.kt)
- [KosyncAccountRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt)
- [KosyncProgressPointer.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncProgressPointer.kt)
- [CreXPath.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/CreXPath.kt)
- [KosyncPositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt)
- [KosyncPeer.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt)
- [KosyncMissingDocument.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncMissingDocument.kt)
- [ServerKind.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/ServerKind.kt)
- [KosyncPositionSyncTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSyncTest.kt)
- [CreXPathTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/data/kosync/CreXPathTest.kt)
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

The KOReader sync (kosync) component is a position-synchronization partner that lives **alongside** a Custom (OPDS) catalog rather than replacing it. A reader who connects to an OPDS catalog without any reading-state support still wants their place in a downloaded book to follow them — for example to a second phone or tablet running KOReader. The kosync protocol answers exactly this question by speaking only percentages and, when an exact anchor is available, a derived CRe XPath string.

Two important design facts shape everything below:

- **kosync is a separate pairing.** It has its own address, its own login, and its own `kosync_peer` database row. Connecting to a Custom catalog does not automatically connect to kosync; disconnecting the catalog never tears down the pairing either.
- **Only a derived key is stored.** The password is hashed into the hex-MD5 auth key the moment it is typed. That key is sealed with the platform Keystore (`CredentialCipher`) before being written to disk. What a leaked database reveals is a credential for this one protocol, not a password the user may have reused elsewhere.

This document explains how `KosyncClient` manages connections, how `KosyncAccountRepository` manages accounts, how `KosyncProgressPointer` turns an exact locator into a CRe XPath, how `CreXPath` performs the derivation, and how `KosyncPositionSync` matches a book first by file hash and then falls back to percentage when the OPDS provider carries no reading state.

**Section sources**
- [0014-kosync.md:1-165](file://docs/adr/0014-kosync.md#L1-L165)

## Project Structure

The kosync implementation is confined to a single package plus a small set of data tables, which keeps the "pair alongside" contract explicit rather than implicit.

```mermaid
graph TB
    subgraph "Custom Catalog Layer"
        Catalog["RemoteServer<br/>(custom kind)"]
    end

    subgraph "Pairing Layer"
        Repo["KosyncAccountRepository"]
        Pairing["KosyncPairing / ProvedKosyncPairing"]
    end

    subgraph "Protocol Layer"
        Client["KosyncClient"]
        Creds["KosyncCredentials"]
    end

    subgraph "Matching Layer"
        PositionSync["KosyncPositionSync"]
        Pointer["KosyncProgressPointer"]
        XPath["CreXPath"]
    end

    subgraph "Persistence"
        PeerDb[("kosync_peer")]
        MissingDb[("kosync_missing_document")]
        ProgressDb[("reading_progress")]
        StateDb[("sync_peer_state")]
    end

    Catalog --> PositionSync
    Repo --> PeerDb
    Repo --> Client
    Repo --> Pairing
    PositionSync --> Client
    PositionSync --> ProgressDb
    PositionSync --> StateDb
    PositionSync --> Pointer
    Pointer --> XPath
    Pointer --> MissingDb
```

**Diagram sources**
- [KosyncAccountRepository.kt:1-289](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt#L1-L289)
- [KosyncClient.kt:1-257](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncClient.kt#L1-L257)
- [KosyncPositionSync.kt:1-759](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L1-L759)
- [KosyncProgressPointer.kt:1-124](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncProgressPointer.kt#L1-L124)
- [CreXPath.kt:1-358](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/CreXPath.kt#L1-L358)
- [KosyncPeer.kt:1-91](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L1-L91)

The pairing table `kosync_peer` holds a single row identified by `SINGLE_ID = 1L`, the normalized mount root, the username, the sealed auth key, and timestamps. A separate `kosync_missing_document` table records books the server has never answered about, so repeated runs do not hammer a missing entry for up to 24 hours.

**Section sources**
- [KosyncPeer.kt:1-91](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncPeer.kt#L1-L91)
- [KosyncMissingDocument.kt:1-24](file://app/src/main/kotlin/com/chmouel/liseur/data/db/KosyncMissingDocument.kt#L1-L24)

## Core Components

### KosyncCredentials

`KosyncCredentials` carries only what is needed on the wire: a username and the hex-MD5 auth key. There is no password field, because the password is hashed the moment it is typed and discarded. The static `keyFor(password)` method reproduces KOReader's derivation using Java's MD5 message digest, formatting each byte as a two-character lower-case hex value.

### KosyncClient

`KosyncClient` is the HTTP boundary over a shared `RemoteHttp` instance. Its constructor configures three things that matter for kosync specifically:

1. **An `Accept` header** — `application/vnd.koreader.v1+json`. Without it the reference server replies 412 before routing, because the header selects the API version.
2. **Redirects disabled** — `followRedirects(false)` and `followSslRedirects(false)`. OkHttp normally follows redirects and strips `Authorization`; kosync signs with custom `x-auth-*` headers instead, which would be forwarded wholesale. No kosync endpoint legitimately redirects since the mount root is typed by the reader, so a `3xx` response means a wrong address, not a hop to take.
3. **Blocking I/O pinned to `Dispatchers.IO`** — every suspend method wraps its call so the signature's promise about thread safety is honoured.

It exposes five public operations: `authorize` (`GET /users/auth`), `register` (`POST /users/create`, body carries the derived key in the `password` field), `getProgress` (`GET /syncs/progress/{document}`), and `putProgress` (`PUT /syncs/progress`). A `getProgress` call returns `null` for both an empty 200 body from the reference server and a `404` from third-party servers.

`putProgress` clamps the percentage into `0.0..1.0` and serializes it twice — once as the numeric `percentage` field the protocol reads, and once as the `progress` string a peer whose engine has no anchor can use. The timestamp field is the epoch millisecond value from stored state divided by 1000, so retries say the same thing they said the first time.

### KosyncAccountRepository

`KosyncAccountRepository` owns the pairing lifecycle and also implements `KosyncPairing`, which separates proving a connection from persisting it. The split matters because a Custom connection has two addresses to prove; proving both before writing either down avoids leaving the reader connected to half of what they typed.

Key methods:

- `connect(url, username, password, register)` — proves first, then adopts if successful.
- `verify(url, username, password, register)` — asks the server and keeps nothing. Refuses cleartext HTTP when registering, and refuses cleartext HTTP toward a public host during authorization while allowing plain HTTP toward `PrivateAddress` hosts, because self-hosted sync servers are commonly run behind a local proxy.
- `ProvedKosyncPairing` — the mount root as it will be stored (scheme filled in, query and fragment stripped). A caller publishing something else with this pairing must use this spelling so rows disagree about which server they target.
- `adopt(pairing)` — writes the pairing down.
- `forget()` — removes the pairing and agreements.
- `restoreBackup(peer)` — used by backup restore; forgets the previous pairing, clears all agreements, and rewrites the stored timestamp through `nextConnectionStamp` so the newest winner wins.

On failure, `SetupFailure.WrongServer`, `BadCredentials`, `InsecureTransport`, `NetworkUnavailable`, `NotConnected`, and `TimedOut` all surface through `SyncReporting` rather than raw exceptions.

### KosyncProgressPointer

`KosyncProgressPointer` is responsible for turning a Liseur `ExactLocatorAnchor` into a CRe XPath string that KOReader opens. It is the bridge between Liseur's Readium anchor model and KOReader's engine-specific position format.

Its `pointer(book, document, locatorJson)` method:

1. Parses the JSON into a `Locator`.
2. Rejects anything that is not an exact anchor.
3. Resolves the book's local file via `openableUri()`, accepting only `file://`.
4. Derives the CRe XPath through `CreXPath.forAnchor`.
5. Verifies the file was not replaced underfoot by re-hashing after the read and comparing timestamps.

A decline — progression-only locator, another edition, ambiguous quote, `content://` book, a chapter past parser limits, or a text run long enough that CREngine would split it — answers `null` cleanly. A null answer is never a failure; the caller sends the percentage it always has. Only a `CancellationException` escapes; ordinary parsing failures are logged at debug level and swallowed.

### CreXPath

`CreXPath.forAnchor(xhtml, fragment, anchor)` derives the CRe XPath from the book's own XHTML bytes. It is ported from liseur-sync's outgoing half, which uses the same rule set the server translates. Text runs are counted the way CrossPoint counts them, one spine item becomes one `DocFragment`, indexes are always spelled out, and the offset is emitted only when no whitespace pair preceding it would confuse KOReader's collapsing.

The class walks the DOM through `BookOrbitEpubPackage.parseSpineXhtml`, building boxes for element siblings and counting text nodes per parent. Hidden elements (`head`, `style`, `script`, `title`, `rp`) keep zero index but still occupy a slot among siblings. Runs longer than the `ENGINE_TEXT_SPLIT` threshold are rejected outright, so a push never blocks on an enormous text node.

### KosyncPositionSync

`KosyncPositionSync` is the `PeerPositionSync` implementation that drives reconciliation. It is registered alongside other partners inside `CompositePositionSync`, which runs the list of peers in turn and keys agreements by `(book_url, peer_id)` so the catalog server's baselines cannot overwrite the kosync partner's.

Important members:

- `peerId` always returns `PeerPositionSync.KOSYNC`.
- `canSync(bookUrl)` requires a paired account, a resolvable book, and `book.isCandidate(account.hasCatalog)`.
- `syncAll`, `syncManually`, `syncBook` all delegate to `run`, with `forceLookup` controlling whether the cached-miss table is consulted.
- `previewBook` probes the server immediately when `forceLookup` is true, otherwise respects the TTL in `kosync_missing_document`.
- `candidates(book, catalogued)` decides scope: when a catalog is connected, only its remote books count; when there is no catalog, every openable book on the phone counts, since that library is all there is.
- `reconcileBook` calls the server once per candidate, then hands the decision to `domain/reconcileReadingState`, which is unchanged — a fourth partner is not a fourth set of rules.

### Book Scope Decision

The crucial scoping rule lives in `isCandidate(catalogued)`:

| Condition | Result | Rationale |
|---|---|---|
| `openableUrl == null` | Rejected | No bytes → no hash → no document name |
| `browseServerId != null` | Rejected | Came from a saved browse catalog; positions stay here |
| `catalogued == false` | Accepted if openable | Standalone kosync covers what is on the phone |
| `catalogued == true && remoteUuid == null` | Rejected | Not downloaded from the connected catalog |
| `catalogued == true && ServerKind.isRemoteUrl(url) == false` | Rejected | Adopted local book keeps its local URL; positions already travel natively |

When no OPDS address is configured, `hasCatalog` is `false`, so `candidates` returns `allOpenable()` and the pairing covers whatever is on the device. When a Custom OPDS catalog is configured, `candidates` returns `allRemote()`, narrowing to downloaded server books.

**Section sources**
- [KosyncClient.kt:1-257](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncClient.kt#L1-L257)
- [KosyncAccountRepository.kt:1-289](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt#L1-L289)
- [KosyncProgressPointer.kt:1-124](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncProgressPointer.kt#L1-L124)
- [CreXPath.kt:1-358](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/CreXPath.kt#L1-L358)
- [KosyncPositionSync.kt:1-759](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L1-L759)
- [ServerKind.kt:1-224](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/ServerKind.kt#L1-L224)

## Architecture Overview

The following diagram shows how the pairing is layered on top of a Custom OPDS connection, with the peer kept independent so the two lifetimes diverge.

```mermaid
sequenceDiagram
    participant User as "Reader"
    participant AccountRepo as "KosyncAccountRepository"
    participant Client as "KosyncClient"
    participant PeerDb as "kosync_peer table"
    participant PositionSync as "KosyncPositionSync"
    participant Pointer as "KosyncProgressPointer"
    participant XPath as "CreXPath"

    User->>AccountRepo: connect(url, username, password)
    AccountRepo->>Client: authorize(rootUrl, credentials)
    Note over Client: Accept header + x-auth-key added
    Client-->>AccountRepo: RemoteResult.Ok or Failed
    alt authorize succeeds
        AccountRepo->>PeerDb: upsert sealed auth key
        PositionSync->>PositionSync: account() loads sealed key
        PositionSync->>PositionSync: candidates() filtered by isCandidate()
        loop each candidate book
            PositionSync->>Client: getProgress(base64-partial-MD5)
            Client-->>PositionSync: KosyncProgress or null
            PositionSync->>PositionSync: reconcileReadingState()
            opt push needed
                PositionSync->>Pointer: pointer(book, document, locatorJson)
                Pointer->>XPath: forAnchor(xhtml, fragment, anchor)
                XPath-->>Pointer: CRe XPath or null
                PositionSync->>Client: putProgress(document, percentage, progress)
            end
        end
    else authorize fails
        AccountRepo-->>User: KosyncSetupOutcome.Failure(reason)
    end
```

**Diagram sources**
- [KosyncAccountRepository.kt:120-220](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt#L120-L220)
- [KosyncClient.kt:90-170](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncClient.kt#L90-L170)
- [KosyncPositionSync.kt:430-576](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L430-L576)
- [KosyncProgressPointer.kt:35-90](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncProgressPointer.kt#L35-L90)

## Detailed Component Analysis

### Connection Management: KosyncClient

`KosyncClient` is deliberately narrow — four endpoints, one credential shape, no session management. Connection state is carried entirely in headers, so a failed call resets nothing; a retry simply resends. This simplicity is what allows `KosyncAccountRepository.proveAuthorised` to probe authorisation cheaply without side effects.

Redirect handling is the one subtle point worth highlighting. Because redirects are disabled, any `3xx` becomes a terminal `RemoteResult.Failed` whose reason is computed by the shared `failureForCode` mapping. The client then treats it as "wrong address" rather than retried, which is correct since no kosync endpoint should redirect. Registering over plain HTTP is rejected earlier by `verify`, but the `prove` branch additionally refuses cleartext toward non-private hosts so that the replayable auth key cannot escape over an untrusted path.

```mermaid
flowchart TD
    Start(["authorize(rootUrl, credentials)"]) --> BuildReq["Build request<br/>with Accept header"]
    BuildReq --> Execute["Execute over Dispatchers.IO"]
    Execute --> Success{"Response successful?"}
    Success -->|Yes| Done(["Return Unit"])
    Success -->|No| Failure(["throw RemoteHttpFailure(failureFor(code))"])
```

**Diagram sources**
- [KosyncClient.kt:95-115](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncClient.kt#L95-L115)

### Account Lifecycle: KosyncAccountRepository

The repository enforces that a saved row is not permission to sync. Three callers consult `hostKosyncPeer`: the settings section, the sync itself, and the foreground policy. The last two are what make the rule effective rather than cosmetic. If the user signed out of calibre-web and signed in somewhere else, a stale `kosync_peer` row stays silent rather than silently starting a second source of truth against a server that knows nothing about it.

`disconnect` is the single door through which a reader's own cleanup reaches the persisted pairing, so recovery paths reuse the same semantics. `restoreBackup` demonstrates the transactional discipline: forget the previous pairing, wipe all agreements, then write the restored peer with a stamp that preserves the newest-wins invariant across multiple backup rows.

```mermaid
stateDiagram-v2
    [*] --> Unpaired
    Unpaired --> Proving : "verify(url, user, pass)"
    Proving --> Unpaired : "Failed(BadCredentials | InsecureTransport | WrongServer)"
    Proving --> Proved : "authorized"
    Proved --> Paired : "adopt(pairing)"
    Proved --> Proving : "retry verify"
    Paired --> Unpaired : "forget()"
    Paired --> Paired : "restoreBackup(peer)"
    Paired --> Unpaired : "account switch or crash"
```

**Diagram sources**
- [KosyncAccountRepository.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt#L1-L120)
- [KosyncAccountRepository.kt:220-289](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt#L220-L289)

### Pointer Storage: KosyncProgressPointer

`KosyncProgressPointer` exists because a percentage alone lands at the right page only when typography and edition match exactly. When Liseur stores an exact anchor, the pointer derives a CRe XPath that KOReader opens, giving a precise landing spot. The derivation is guarded by multiple invariants so a failed attempt degrades gracefully rather than failing the whole push:

| Guard | Outcome |
|---|---|
| Locator is not exact | Return `null` (use percentage) |
| Local file cannot be resolved | Return `null` |
| `file://` scheme absent | Return `null` |
| Hash mismatch before XPath computation | Return `null` |
| Spine href not found | Return `null` |
| Chapter size exceeds maximum | Return `null` |
| XPath lookup ambiguous | Return `null` |
| File replaced mid-read (stamp changed) | Return `null` |

Because only an exact anchor survives, progression-only locators intentionally fall through to percentage. This is the correct behavior: converting a "how far through" into "which words were on" would claim precision nobody measured.

```mermaid
flowchart TD
    Entry(["pointer(book, document, locatorJson)"]) --> Parse["Parse Locator JSON"]
    Parse --> Exact{"Is exact anchor?"}
    Exact -->|No| Null1(["Return null"])
    Exact -->|Yes| Local["Resolve file:// URI"]
    Local --> FileOk{"File ok?"}
    FileOk -->|No| Null1
    FileOk --> Stamp1["Record FileStamp"]
    Stamp1 --> Hash1{"Hash == document?"}
    Hash1 -->|No| Null1
    Hash1 --> Derive["Derive CRe XPath"]
    Derive --> Stamp2["Re-check FileStamp"]
    Stamp2 --> StampOk{"Still same?"}
    StampOk -->|No| Null1
    StampOk --> Verify["Re-hash again"]
    Verify --> FinalOk{"Hash == document?"}
    FinalOk -->|No| Null1
    FinalOk --> SameGen{"Same generation & URI?"}
    SameGen -->|No| Null1
    SameGen --> Done(["Return XPath"])
```

**Diagram sources**
- [KosyncProgressPointer.kt:35-100](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncProgressPointer.kt#L35-L100)

### XPath Derivation: CreXPath

`CreXPath` mirrors the server's outgoing half so both sides produce identical strings. The algorithm walks the XHTML DOM and builds a `Chapter` structure tracking element `Box` objects indexed by sibling name, plus `Run` objects carrying the text node content, its 1-based index among parent text nodes, hidden/blank flags, and parent chain.

Several deliberate design choices appear in the code:

- **Entity and entity-expansion are delegated** to `BookOrbitEpubPackage.decodeXmlBytes`, which keeps comments and CDATA as distinct nodes and expands entities inline — exactly how CrossPoint splits a text run, and the hardening that is reviewed separately.
- **Long runs short-circuit early.** `longestSourceRun` scans for `<` markers and treats `<![CDATA[` sections specially; a run exceeding `ENGINE_TEXT_SPLIT` yields `null`, which the caller converts to a percentage.
- **Hidden elements keep indices at zero** but still count as slots among siblings, matching CrossPoint semantics.
- **Whitespace-collapse safety.** Before emitting an offset, the algorithm checks that no blank sibling precedes the target run. KOReader drops an ASCII whitespace character that follows another one before counting, so a run prefixed by such a pair would shift the text-node index. Pointing at the start of the run instead lets both engines agree.

```mermaid
flowchart TD
    Anchor(["forAnchor(xhtml, fragment, anchor)"]) --> LongRun{"longestSourceRun <= ENGINE_TEXT_SPLIT?"}
    LongRun -->|No| Null(["Return null"])
    LongRun -->|Yes| Spine["Parse spine XHTML"]
    Spine --> Chapter["Build Chapter(Box hierarchy)"]
    Chapter --> Block["lookup(chapter, cssSelector)"]
    Block --> Found{"Block found?"}
    Found -->|No| Null
    Found --> Quote["Extract before+highlight+after"]
    Quote --> Occurs{"Occurrences in block == 1?"}
    Occurs -->|No| Null
    Occurs --> Run["runAt(block, want)"]
    Run --> Hidden{"run.hidden or run.blank?"}
    Hidden -->|Yes| Null
    Hidden --> Sibling{"Any blank sibling before?"}
    Sibling -->|Yes| Null
    Sibling --> Steps["Collect parent chain"]
    Steps --> Depth{"steps.size <= MAX_STEPS?"}
    Depth -->|No| Null
    Depth --> Emit(["Build CRe XPath string"])
```

**Diagram sources**
- [CreXPath.kt:30-358](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/CreXPath.kt#L30-L358)

### Matching Strategy: KosyncPositionSync

Matching happens in `reconcileBook`. The sequence is:

1. **Compute the document name.** `fingerprints.of(book)?.partialMd5` produces the KOReader partial MD5 of the file bytes. A book whose file cannot be read simply returns an empty outcome rather than a failure.
2. **Probe the server.** `client.getProgress(baseUrl, credentials, document)` asks where the server thinks the reader is. A `404` or empty body is treated as "never heard of this document", returning `null` rather than failure.
3. **Persist the remote state.** If the server reported anything, clear the missing-document marker and persist pending state under `(bookUrl, account.peerId)`.
4. **Cache negative results.** If the server said nothing and the cache-miss conditions hold, record the miss for 24 hours so repeated runs do not repeat the round trip.
5. **Decide whether reconciliation is needed.** `needsReconciling(remotePresent, pendingExists, dirty)` evaluates local vs. remote plus baseline. A "forgotten" condition — remote `null`, no pending, baseline present, local present — signals the server has lost the record and should be told the current place anyway.
6. **Merge through the shared function.** `reconcileReadingState` receives local, remote, baseline, dirty flags, and unread override flags, returning one of `InSync`, `Pull(state)`, `Push(state)`, or `AdoptStatus(status)`.
7. **Act.** `act` applies the decision. For `Push`, it first derives the exact pointer, then calls `client.putProgress`, and finally settles state only if the network call succeeded. For `Pull`, it applies the unattended peer pull and settles the resulting revision.

The "match by hash then fallback to percentage" rule is implemented in `putProgress`, where the percentage is serialized both as a number and as a string, and in the preview/pull path where `remote.percentage` populates `SyncPreview.local`/`remote`. When the OPDS provider carries no reading state, `remote` is `null` and the reader's own `stored.totalProgression` drives everything.

```mermaid
flowchart TD
    Start(["reconcileBook(account, identity, book)"]) --> Hash["Compute partial-MD5 -> document"]
    Hash --> Probe["getProgress(document)"]
    Probe --> ServerResp{"Server responded?"}
    ServerResp -->|Yes| Persist["Persist pending state"]
    ServerResp -->|No| CacheMiss{"Can cache miss?"}
    CacheMiss -->|Yes| MarkMiss["Mark kosync_missing_document"]
    CacheMiss -->|No| Dirty
    Persist --> Dirty{"agreed || forgotten"}
    Dirty --> Need["needsReconciling(...)"]
    Need -->|No| Empty(["Return BookOutcome()"])
    Need -->|Yes| Merge["reconcileReadingState(...)"]
    Merge --> Decision{"Decision"}
    Decision -->|"InSync"| Settle["Settle baseline"]
    Decision -->|"Pull"| ApplyPull["applyUnattendedPeerPull"]
    Decision -->|"Push"| Derive["exactPointer()"]
    Decision -->|"AdoptStatus"| Adopt["adoptPeerStatus"]
    ApplyPull --> End(["Return moved or UNRESOLVED"])
    Settle --> End
    Derive --> Put["putProgress(document, percentage, progress)"]
    Put --> Settled["Settle state"]
    Settled --> End
    Adopt --> End
```

**Diagram sources**
- [KosyncPositionSync.kt:470-576](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L470-L576)
- [KosyncPositionSync.kt:576-640](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L576-L640)

## Dependency Analysis

The kosync layer depends inward on networking, domain merge logic, and persistence, and outward on nothing else. Its only real coupling to the rest of the app is through `PeerPositionSync` (the interface consumed by `CompositePositionSync`), `ServerKind.hostsKosyncPeer`, and `DeviceIdentity`.

```mermaid
classDiagram
    class KosyncClient {
        +authorize(rootUrl, credentials) RemoteResult~Unit~
        +register(rootUrl, username, password) RemoteResult~Unit~
        +getProgress(rootUrl, credentials, document) RemoteResult~KosyncProgress?~
        +putProgress(rootUrl, credentials, document, percentage, progress, device, deviceId, timestampMs) RemoteResult~Unit~
    }

    class KosyncCredentials {
        +String username
        +String key
        +keyFor(password) String
    }

    class KosyncProgress {
        +Double percentage
        +String device
        +String deviceId
        +Long timestamp
    }

    class KosyncAccountRepository {
        +Flow~KosyncPeer?~ peer
        +current() KosyncPeer?
        +connect(url, username, password, register) KosyncSetupOutcome
        +verify(url, username, password, register) KosyncProbe
        +forget() void
        +restoreBackup(peer) void
    }

    class KosyncPositionSync {
        +String peerId
        +syncAll(snapshot) SyncOutcome
        +syncManually(snapshot) SyncOutcome
        +syncBook(bookUrl, forceLookup) SyncOutcome
        +canSync(bookUrl) Boolean
        +previewBook(bookUrl, forceLookup) PreviewOutcome
        -candidates(book, catalogued) List~Book~
        -isCandidate(catalogued) Boolean
        -reconcileBook(account, identity, book, forceLookup) BookOutcome
        -act(account, identity, book, document, stored, state, decision) BookOutcome
        -exactPointer(book, document, locatorJson) String?
    }

    class KosyncProgressPointer {
        +pointer(book, document, locatorJson) String?
        -derive(book, document, locatorJson) String?
        -localFile(book) File?
        -xpathIn(file, href, anchor) String?
    }

    class CreXPath {
        +forAnchor(xhtml, fragment, anchor) String?
        -chapter(document) Chapter
        -derive(chapter, fragment, anchor) String?
    }

    KosyncAccountRepository --> KosyncClient : "proves credentials"
    KosyncPositionSync --> KosyncClient : "reads/writes progress"
    KosyncPositionSync --> KosyncProgressPointer : "derives exact anchor"
    KosyncProgressPointer --> CreXPath : "builds XPath"
    KosyncClient --> KosyncCredentials : "uses"
    KosyncClient --> KosyncProgress : "returns"
    KosyncAccountRepository --> KosyncPeer : "persists"
```

**Diagram sources**
- [KosyncClient.kt:25-170](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncClient.kt#L25-L170)
- [KosyncAccountRepository.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncAccountRepository.kt#L1-L120)
- [KosyncPositionSync.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L60-L200)
- [KosyncProgressPointer.kt:35-100](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncProgressPointer.kt#L35-L100)
- [CreXPath.kt:30-358](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/CreXPath.kt#L30-L358)

The dependency on `ServerKind` is a deliberate one-directional gate. `hostsKosyncPeer` returns `true` only for `CUSTOM`, which keeps the pairing off for calibre-web, Komga, and liseur-sync. These servers carry positions natively, so adding kosync beside them would leave one book with two unresolvable sources of truth. `syncAbility` for `CUSTOM` is `NONE` until a kosync partner is paired, at which point the kosync column of the position-sync comparison takes over.

**Section sources**
- [ServerKind.kt:1-224](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/ServerKind.kt#L1-L224)
- [KosyncPositionSync.kt:300-430](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSync.kt#L300-L430)

## Performance Considerations

Several behaviors exist purely to keep kosync cheap relative to a full catalog walk:

- **One GET per candidate.** kosync has no list endpoint, so `candidates()` iterates local books and issues one progress request each. The run stops early the first time the server stops answering, avoiding a connect timeout per remaining book.
- **24-hour negative cache.** `kosync_missing_document` expires stale misses, preventing a permanent "never heard of this document" state from being hammered on every background run. `hasCachedMiss` compares both the timestamp window and the local/cached state to avoid serving a stale entry after the book was updated.
- **No full-library scan when syncing one book.** `candidates(book = bookUrl)` narrows to a single row, sidestepping the whole shelf.
- **Lazy file hashing.** `fingerprints.of(book)` is asked only after the document-name guard passes, so an unavailable book costs nothing beyond a null.
- **CRe XPath derivation short-circuits.** Long runs, unparseable documents, unknown spine entries, and duplicate quotes all return `null` before any heavy work, and the whole block is caught by a single exception handler that logs at debug level and returns `null`.
- **Timestamps come from storage, not the clock.** `timestampMs` is read from `stored.updatedAt`, so retries send the same value. The wire value is seconds rather than milliseconds, converted at the call site.

The biggest cost driver is the file read itself. `KosyncProgressPointer` opens the EPUB archive once per book and parses the relevant chapter XML, so books with large chapters dominate the per-run cost — which is precisely why `MAX_XML_BYTES` and `ENGINE_TEXT_SPLIT` bounds exist.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### "Pairing is shown but no requests go out"

Check `ServerKind.hostsKosyncPeer` for the currently connected server. A `calibre-web`, `komga`, or `liseur-sync` connection answers `false`, so any leftover `kosync_peer` row stays silent. The test suite asserts this explicitly for every non-custom kind.

If nothing is connected at all, `hostsPairing` asks the external-library-sync backend; only when a flavor-provided backend is active does the peer continue, which is how Drive retains the pairing it found while carrying no positions to disagree with.

### "Pairing refused with InsecureTransport"

Two branches reject plain HTTP: `verify` rejects it entirely when `register` is true, because registration sends the raw password; `prove` rejects it for any non-private host, because the derived auth key is replayable and traveling in cleartext defeats the purpose. Plain HTTP remains allowed toward a `PrivateAddress`, which is how most self-hosted sync servers actually run.

### "WrongServer or BadCredentials"

`wrongUrl` in `normalise` rejects malformed mount roots. `BadCredentials` surfaces when the username is empty or the server rejects the auth key. `RightServer` surfaces when the server answers 404 on `users/auth` — meaning the URL is reachable but not a kosync server. Both map through `setupReason` from the underlying `RemoteResult.Failed`.

Note that `verify` deliberately does not fall back to registration. The comment in `connect` warns that against a stock kosync server, automatic retry-as-register would turn a typo into a fresh junk account. Registration is only attempted when the caller explicitly sets `register = true`.

### "Match by hash failed after changing files"

kosync names documents by the KOReader partial MD5 of the file bytes. If you replace an EPUB with a differently packaged copy of the same work, the hash changes and the server treats it as a brand-new document. This is documented as the protocol's nature rather than a defect: two copies of one work have different hashes and therefore do not exchange positions.

After a file change, `KosyncProgressPointer.derive` re-hashes both before and after the XPath computation and compares `FileStamp.length` and `modified`; if the file was swapped mid-read, the pointer resolves to `null` and the push falls back to percentage.

### "Malformed anchors land at the wrong place"

A malformed anchor is simply not derivable, so `pointer` returns `null` and the percentage travels instead. Common causes:

- The locator is not exact — progression-only locators intentionally become percentage.
- The CSS selector does not resolve to a block in the current spine item.
- The `before + highlight + after` quote occurs more than once inside the block.
- The file differs from the one recorded in the hash, even by a single byte.

To recover, ensure the same edition is on the device. A re-download of the same OPDS entry usually restores the expected bytes.

### "Cookie expired or unauthorized"

The reference server answers 401 when the auth key does not match. `setupsReason` maps HTTP codes into `SetupFailure` values: `BadCredentials`, `WrongServer`, `TimedOut`, `NetworkUnavailable`, and `NotConnected`. On an expired cookie the user must reconnect through the settings screen, which calls `connect` and provably re-establishes the session before adopting the pairing.

### "Server unreachable — run stopped early"

The first book that returns `unreachable` causes `run` to break the loop and report the failure. `Log.i(TAG, "Stopping the run early: ...")` records the label. Subsequent books are not queried, which prevents the run from spending connect-timeout-per-book against an offline server. The status reported is `Syncing` while iterating and either `Synced(at)` or `Failed(failure)` after.

### "Positions reset after restore"

If a database is restored onto a phone whose Keystore cannot decrypt the sealed key, `peer.credentials` returns `null`, and the run reports `Unavailable`. The fix is to reconnect and re-prove; `restoreBackup` handles this case by forgetting the old row, clearing all agreements, and rewriting the restored peer with a new stamp.

```mermaid
flowchart TD
    Problem(["Sync did not match"]) --> CheckServer{"hostsKosyncPeer?"}
    CheckServer -->|No| FixServer["Connect CUSTOM kind"]
    CheckServer -->|Yes| CheckAuth{"Authorized?"}
    CheckAuth -->|No| FixAuth["Reconnect settings page"]
    CheckAuth -->|Yes| CheckHash{"Hash matches server?"}
    CheckHash -->|No| Change["Redownload same edition"]
    CheckHash -->|Yes| CheckAnchor{"Exact anchor derivable?"}
    CheckAnchor -->|No| Fallback["Percentage will be sent"]
    CheckAnchor -->|Yes| CheckFile{"File untouched during read?"}
    CheckFile -->|No| Retry["Retry after saving file"]
    CheckFile -->|Yes| CheckReach{"Server reachable?"}
    CheckReach -->|No| Network["Restore connectivity"]
    CheckReach -->|Yes| Manual["Manual sync or wait for background run"]
```

[No sources needed since this diagram shows conceptual troubleshooting workflow, not actual code structure]

**Section sources**
- [KosyncPositionSyncTest.kt:60-120](file://app/src/test/kotlin/com/chmouel/liseur/data/kosync/KosyncPositionSyncTest.kt#L60-L120)
- [KosyncClient.kt:170-257](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncClient.kt#L170-L257)
- [KosyncProgressPointer.kt:50-124](file://app/src/main/kotlin/com/chmouel/liseur/data/kosync/KosyncProgressPointer.kt#L50-L124)

## Conclusion

The kosync provider is a carefully scoped positioning partner that plugs into a Custom (OPDS) catalog without taking ownership of it. Its design decisions are consistently motivated by the constraint that only a downloaded book can be hashed, and that the same book packaged differently must not collide:

- **Separate pairing, separate lifetime.** `kosync_peer` is a single-row table with its own `addedAt` stamp and `position_synced_at` cursor. Disconnecting the catalog never tears it down.
- **Derived key only.** Password is hashed at input time; only the sealed hex-MD5 key touches disk.
- **Hash-first matching.** Books are named by KOReader's partial MD5; mismatches after content change degrade to percentage.
- **Percentage as universal fallback.** The `progress` string carries the percentage for any peer without an anchor, while the CRe XPath is a derived convenience that never fails upward.
- **Conservative scoping.** `isCandidate` rejects locally adopted books, browse-catalog books, and undownloaded books, keeping the run bounded to server books when a catalog is present and to the whole phone's library otherwise.
- **Forgiving degradation.** Malformed anchors, missing spine entries, and file races return `null` rather than errors; only cancellation escapes.

For users, the practical flow is: pair the kosync address next to your Open Catalog in the settings screen, verify the pairing by checking that `positions are synced here` appears for a downloaded book, and rely on the percentage to land at roughly the right page while an exact anchor gives the exact passage. For developers, the rule of thumb is to route any new behavior through `reconcileReadingState` so the merging remains provider-neutral.

[No sources needed since this section summarizes without analyzing specific files]