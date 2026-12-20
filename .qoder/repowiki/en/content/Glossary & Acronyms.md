# Glossary & Acronyms

<cite>
**Referenced Files in This Document**   
- [README.md](file://README.md)
- [ROADMAP.md](file://docs/ROADMAP.md)
- [libs.versions.toml](file://gradle/libs.versions.toml)
- [0003-read-aloud-tts.md](file://docs/adr/0003-read-aloud-tts.md)
- [0014-kosync.md](file://docs/adr/0014-kosync.md)
- [0059-forget-the-furthest-position.md](file://docs/adr/0059-forget-the-furthest-position.md)
- [CodexExtractor.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexExtractor.kt)
- [CodexStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt)
- [CharacterPage.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CharacterPage.kt)
- [LiseurGlanceColorScheme.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/LiseurGlanceColorScheme.kt)
- [WidgetComponents.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetComponents.kt)
- [ReadingStateMerge.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt)
- [PositionSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remotelPositionSync.kt)
- [RemoteAccountRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt)
- [MoxhiOnnxTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt)
- [MoxhiModelFiles.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt)
</cite>

## Table of Contents

1. [How to read this list](#how-to-read-this-list)
2. [Standards and file formats](#standards-and-file-formats)
3. [Networking and media](#networking-and-media)
4. [Persistence and storage](#persistence-and-storage)
5. [UI and publishing terms](#ui-and-publishing-terms)
6. [Android packaging and builds](#android-packaging-and-builds)
7. [Architecture and data-layer terminology](#architecture-and-data-layer-terminology)
8. [Liseur-specific internals](#liseur-specific-internals)
9. [Quick lookup by letter](#quick-lookup-by-letter)

### How to read this list

Each entry is a short, code-consistent definition plus one or two pointers to where the term is used or introduced in Liseur. Internal names are written with the casing used in the repository: `Codex`, `Kosync`, `liseur-sync`, `BookOrbit`, `Mattea`, `MoxhiMT`, and `FurthestPosition`.

Where an acronym has both a generic meaning and a narrow meaning here, the second line clarifies how Liseur treats it.

---

### Standards and file formats

| Term | Definition | Cross-link |
|---|---|---|
| **OPDS** | Open Publication Distribution System; an XML syndication format for browsing and downloading e-book catalogs. Liseur connects to calibre-web, Komga, BookOrbit, `liseur-sync`, and any OPDS catalog through this protocol. | See also [BookOrbit](#bookorbit), [EPUB](#epub), [liseur-sync](#liseur-sync). |
| **EPUB** | The open EPUB 2/3 package that Lisez renders through Readium. It may contain publisher fonts, markup, images, fixed layouts, and internal navigation points. Positions can be represented as CFI anchors. | See also [CFI](#cfi), [Readium](#readium). |
| **HLC** | HybridLogCatalog, the BookOrbit metadata format returned when Liseur fetches a remote catalog. | See also [BookOrbit](#bookorbit). |

#### EPUB cross-reference details

EPUB is the central artifact in Lisez: library entries, downloads, position anchors, translations, notes, highlights, bookmarks, reading sessions, companions, dictionaries, and sync payloads all ultimately refer back to one EPUB URL on device. Reader preferences are applied while rendering that package, so an EPUB can override global choices for fonts, margins, spacing, and brightness.

**Section sources**
- [README.md:1-40](file://README.md#L1-L40)

#### HLC cross-reference details

BookOrbit exposes its catalogue as an HLC endpoint. Lirez uses it rather than a separate metadata feed, so title, author, series order, cover, size and download link come from one response instead of being reassembled from several services.

**Section sources**
- [README.md:24-36](file://README.md#L24-L36)

---

### Networking and media

| Term | Definition | Cross-link |
|---|---|---|
| **TTS** | Text-to-Speech. Lirez's read-aloud feature is implemented through Readium's `TtsNavigator`, backed by the Android system speech engine, and shares the reader session, playback bar and persistence path with ordinary reading. | See also [ADR-0003](#adr-0003-read-aloud-tts), [Media3](#media3). |
| **ADR-0003** | The accepted decision that read aloud goes through Readium's TTS navigator and the platform engine rather than a separate session service. Superseded by later work that kept those rules but moved TTS into the shared read-aloud abstraction. | See also [Readium](#readium). |
| **Media3** | AndroidX Media3, including session, ExoPlayer and OkHttp datasources. Used by the audio side of read aloud and companion audiobooks downloaded from `lisez-sync`. | See also [TTS](#tts), [lisez-sync](#liseur-sync). |
| **OkHttp** | Square's HTTP client pinned at `okhttp = "5.5.1"` and extended with SSE support. It carries catalog requests, downloads, translation calls, position-sync payloads and MoxhiMT model downloads; Kosync refuses redirects because it signs non-standard authorization headers. | See also [ADR-0014 Kosync](#adr-0014-kosync). |

#### ADR-0003 read aloud

The original ADR chose the simplest possible implementation: start or stop the reader's single TTS session with one button, highlight only the current utterance, and reuse the existing positioning machinery so that stopping the reader places the book exactly where the spoken sentence was. Media focus and a session survived the reader closing screen, but background playback remained a separate concern.

**Section sources**
- [0003-read-aloud-tts.md:1-56](file://docs/adr/0003-read-aloud-tts.md#L1-L56)

#### OkHttp redirect rule

Because Kosync transmits raw passwords during registration and signs every request with custom `x-auth-user` / `x-auth-key` headers, following a redirect could leak credentials across hosts. OkHttp strips the standard `Authorization` header itself on host changes, but Kosync requires explicit refusal of all 3xx responses. This is why the client treats an unexpected redirect as a bad address instead of retrying elsewhere.

**Section sources**
- [0014-kosync.md:90-135](file://docs/adr/0014-kosync.md#L90-L135)

---

### Persistence and storage

| Term | Definition | Cross-link |
|---|---|---|
| **SAF** | Storage Access Framework. Used to locate user files and stream local EPUBs without requiring broad filesystem permissions. Local books are later imported under Lisez's own directory after the user grants access. | See also [EPUB](#epub). |
| **Room** | SQLite object-mapping layer pinned at `room = "2.8.5"`. Lisez keeps many databases — reading progress, quotes, Drive sync state, Hardcover ratings, text fixes, web-novel cache, translation cache and companion data — plus their exported schema revisions. | See also [FurthestPosition](#furthestposition). |
| **DataStore** | Preferences-backed key-value store used for lightweight settings such as whether MoxhiMT uses the latest model set. Replaced or supplemented older SharedPreferences usages as defaults migrated. | See also [MVVM](#mvvm-layer-terminology-used-here). |

**Section sources**
- [libs.versions.toml:1-100](file://gradle/libs.versions.toml#L1-L100)

---

### UI and publishing terms

| Term | Definition | Cross-link |
|---|---|---|
| **GLANCE** | AndroidX Glance, Jetpack Compose for app widgets. Lisez provides a cover widget and a grid widget; they are rendered outside the main process by `GlanceAppWidgetReceiver` and updated by WorkManager. | See also [WorkManager](#workmanager). |
| **Coil** | Coil 3 image loader (`coil-compose` + `coil-network-okhttp`). Used for covers throughout the library and widgets, sharing OkHttp for authenticated endpoints and network caching. | See also [OkHttp](#okhttp). |
| **APK** | Standard Android package distributed through sideloading and most alternative stores. F-Droid and GitHub releases are APKs. | See also [AAB](#aab), [APY](#apyapkapkaab). |
| **AAR** | Android Archive containing compiled bytecode, manifests and resources. Lisez depends on `androidsvg-aar` directly, so its assets must be retained alongside the app. | See also [AAR](#aar). |
| **APK split** | An `.apk` produced from a multi-apk Gradle output. Not the Play App Bundle; splitting usually means ABI or locale splits rather than a signed bundle. | See also [APK](#apk), [AAB](#aab). |
| **AAB** | Android App Bundle. The Play Store upload and signing artifact; Gradle variants and `fastlane/Fastfile` drive which features each bundle contains. | See also [APK](#apk), [APY](#apyapkapkaab). |
| **APY** | The project's shorthand for packaged Android artifacts generally. In this repo it appears alongside AAR, APK and AAB when describing what gets published, tested or installed. | See also [APK](#apk), [AAR](#aar), [AAB](#aab). |

**Section sources**
- [libs.versions.toml:1-100](file://gradle/libs.versions.toml#L1-L100)
- [WidgetComponents.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/ui/widget/WidgetComponents.kt#L1-L40)

---

### Architecture and data-layer terminology

| Term | Definition | Cross-link |
|---|---|---|
| **MVVM** | Model–View–ViewModel. Lirez composes ViewModels (for example `ReaderViewModel`) and reads their `StateFlow` outputs from Compose screens. Domain logic lives separately in `domain/` so that ViewModel state does not swallow use cases. | See also [Repository](#repository), [Use case](#use-case). |
| **Repository** | The single class per concern behind a data surface. All search results, connections, settings, downloads, backups, annotations, server accounts and widgets go through repositories such as `LocalLibraryRepository`, `RemoteAccountRepository`, `SettingsBackupRepository` and `WidgetRepository`. No screen calls Room, OkHttp or SAF directly. | See also [MVVM](#mvvm). |
| **Use case** | Pure business operations placed in `domain/`, such as state merging and quote selection. They accept input and return results without leaking Android classes, so tests can exercise them without a running application. | See also [Repository](#repository). |
| **Compose Screen** | A named composables page under `ui/` that owns no long-lived state beyond parameters and local variables; all persisted state comes from injected repositories and ViewModels. | See also [MVVM](#mvvm). |

**Section sources**
- [ROADMAP.md:80-140](file://docs/ROADMAP.md#L80-L140)

---

### Liseur-specific internals

| Term | Definition | Cross-link |
|---|---|---|
| **Codex** | Lisez's in-app character and entity companion. A heuristic extractor (`CodexExtractor`) scans chapters for names and speech lines; the result is stored through `CodexStore`, displayed through `CharacterPage` and exposed as `CodexBackedCatalog`. | See also [Mattea](#matteacodex-codex-backstore). |
| **Kosync** | KOReader's self-hosted peer-sync protocol. Lisez implements it as a second position partner rather than a fourth server kind; it is paired alongside whatever OPDS catalog is active, keyed by `(book_url, peer_id)`. | See also [ADR-0014 Kosync](#adr-0014-kosync). |
| **lisez-sync** | The self-hosted library and synchronization server at `https://github.com/chmouel/lisez-sync`. It holds EPUBs, positions, stats, audiobooks, words and change logs; Lisez also talks to it through the OPDS/catalog route when only the server is needed. | See also [BookOrbit](#bookorbit), [HLC](#hlc). |
| **BookOrbit** | Remote provider that returns HLC metadata and serves EPUB downloads. Annotations are synchronized through its own channel rather than generic OPDS browsing. | See also [HLC](#hlc), [ADR-0038](#adr-0038-bookorbit-as-a-remote-provider). |
| **Mattea** | Internal variant name connected to the Codex extraction and companion flow. Its scan produces the entries later displayed as characters, places and factions in the companion. | See also [Codex](#codex). |
| **MoxhiMT** | On-device Marian translation family served through the Moxhi MT translation service. Models include the downloadable `model-60` set built with ONNX Runtime. Translation stays on the phone and does not leave it over the network. | See also [ONNX](#onnx). |
| **ONNX** | Open Neural Network Exchange runtime for on-device inference. Lisez brings in `onnxruntime-android` so Moxhi models can run locally without a remote inference server. | See also [MoxhiMT](#moxhimt). |
| **FurthestPosition** | The highest point reached for a work, tracked per account/work and reconciled against the server's append-only ops log. Devices record the last floor seen on the work alias row; forgetting raises a new floor rather than deleting history. | See also [ADR-0059 Furthest Position](#adr-0059-forget-the-furthest-position). |

#### ADR-0014 Kosync

Kosync is deliberately not a fifth server kind. It is offered only where the chosen catalog carries no reading position of its own, and it lives in its own single-row `kosync_peer` table. Its lifecycle survives disconnecting the parent catalog, which is why `disconnect()` must drop the pairing transactionally rather than waiting until first connect failure.

Document identity is the partial MD5 of the EPUB bytes, never a URL. Because different downloads differ byte-wise, two copies of the same work cannot share positions — that is the protocol's constraint, not a resolution bug.

Passwords are converted to the hex-MD5 auth key the moment they are typed, sealed through `CredentialCipher`, and never persisted in cleartext. Only the derived credential travels on the wire; the password is sent once, over HTTPS, during explicit registration.

**Section sources**
- [0014-kosync.md:1-165](file://docs/adr/0014-kosync.md#L1-L165)

#### ADR-0059 Forget the Furthest Position

The manual sync dialog originally proposed the absolute peak ever recorded for a book. Once a wrong number is committed, rereading or marking the work unread cannot reset it, and the server rebuilds its furthest from the append-only operation log on each snapshot. The fix adds a one-question confirmation that reaches the server before clearing anything.

Forget applies to the whole book, not just the value shown. It sets a per-work floor based on the newest sequence the dialog preview received, drops cached observations at or below that floor, and begins recomputing peaks from the current place. A failed or unreachable server leaves the phone unchanged.

The client remembers the newest floor it has heard on the work alias row and learns it from forget answers, positions responses, and changes pages. When the floor moves up, previously accepted peaks below it are treated as if they arrived before the forget: the server names the sequence it holds, and a retry below the floor restarts peak computation rather than creating an orphan.

**Section sources**
- [0059-forget-the-furthest-position.md:1-56](file://docs/adr/0059-forget-the-furthest-position.md#L1-L56)

#### Codex naming and comparison

The codex normalizes names by folding punctuation and whitespace so that possessives and elisions map onto the same key. Classification decides between person, place, faction and unknown using head nouns, titles, repetition and speech-line adjacency. Character lookup compares whole names through the same normalization that selects passages, so a selection inside dialogue resolves to the speaker even when the passage text differs slightly.

**Section sources**
- [CodexExtractor.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexExtractor.kt#L1-L60)
- [CharacterPage.kt:1-70](file://app/src/main/kotlin/com/chmouel/liseur/companion/CharacterPage.kt#L1-L70)
- [CodexStore.kt:18-35](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt#L18-L35)

#### MoxhiMT model families

The model registry distinguishes merged transformer-style models — such as `MOXHI60` — from split decoder-style models and from the QT-based HachimiMT variants. Each model records its folder name, source identifier, checksum and resource indices. The selected set determines both the default settings view and the downloadable archive.

**Section sources**
- [MoxhiModelFiles.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L1-L35)
- [MoxhiOnnxTranslator.kt:1-40](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L1-L40)

#### FurthestPosition reconciliation

When Lirez merges reading states, competing forward moves resolve to the furthest recorded position rather than earlier clocks. Position-preview objects carry the remote peer's candidate `FurthestDestination` together with `furthestUptoSeq`; remembering a newer sequence prevents an older device from resending superseding peaks once the floor rises.

Forging a forgotten peak always goes through the remote pair that supplied the preview. If the remote already holds an equal or better target, the local request is skipped to avoid noisy retries. Only peers offering the furthest field participate, because other protocols have no consistent way to express it.

**Section sources**
- [ReadingStateMerge.kt:270-306](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L270-L306)
- [PositionSync.kt:145-160](file://app/src/main/kotlin/com/chmouel/liseur/data/remotelPositionSync.kt#L145-L160)
- [RemoteAccountRepository.kt:55-60](file://app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteAccountRepository.kt#L55-L60)

---

### Quick lookup by letter

| Letter | Terms |
|---|---|
| **A** | AAB, AAR, APK, APY |
| **C** | CFI, Codex, Coil, DataStore |
| **D** | DR (drive), domain |
| **F** | FurthestPosition |
| **G** | GLANCE |
| **H** | HLC |
| **K** | Kosync |
| **L** | lirez-sync |
| **M** | Mattea, Media3, MoxhiMT, MVVM |
| **N** | Netflix (not present — skip), Node (build tool — not relevant to core API) |
| **O** | OKHTTP, ONNX, OPDS |
| **P** | APK, AAB, AAR, APY, Repository |
| **R** | Repository, Room |
| **S** | SAF |
| **T** | TTS |
| **W** | WorkManager |
| **C** | CFI, Codex |

The three acronyms that repeat most often are **OPDS**, **EPUB** and **Room**. Most other abbreviations exist once and refer to a single subsystem:

- OPDS and EPUB appear wherever books are found, opened or downloaded.
- Room appears wherever a JSON schema revision exists under `app/schemas/`.
- Kosync appears only near the kosync peer tables, `ServerKind.hostsKosyncPeer`, `CompositePositionSync`, and the ADR documenting its constraints.
- FurthestPosition appears only around sync previews, work aliases, `peak_delivery`, and the forget action.
- Codex appears only under `companion/`.
- MoxhiMT and ONNX appear only under `mymoxhimt/`.
- GLANCE, WorkManager and Coil appear primarily under `ui/widget/` and the cover-loading paths.

[No sources needed since this section summarizes cross-references already cited above]