# Settings Backup & Restore

<cite>
**Referenced Files in This Document **
- [SettingsBackupRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt)
- [BackupEncryption.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt)
- [AnnotationBackup.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/AnnotationBackup.kt)
- [ReadingPositionBackup.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingPositionBackup.kt)
- [BookBackup.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/BookBackup.kt)
- [SessionBackup.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/SessionBackup.kt)
- [TranslationBackup.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/TranslationBackup.kt)
- [CompanionBackup.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/CompanionBackup.kt)
- [AppSettings.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/AppSettings.kt)
- [0071-backups-carry-books-and-reading-sessions.md](file://docs/adr/0071-backups-carry-books-and-reading-sessions.md)
- [0034-settings-travel-by-when-they-were-changed.md](file://docs/adr/0034-settings-travel-by-when-they-were-changed.md)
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
This document is the authoritative archive specification for Liseur’s Settings Backup and Restore feature. It describes the versioned ZIP format, the allowlisted file set, checksum validation, the encrypted accounts file, every included backup domain, how timestamps drive incremental matching on restore, and the full restore validation and preview-before-apply flow. It also documents worked export and restore flows, recovery from partially applied restores, and edge cases such as incompatible versions, oversized archives, and corrupted manifests. The two governing ADRs are referenced throughout: the “settings travel by change time” policy (ADR 34) and the “backups carry books and reading sessions” decision (ADR 71).

## Project Structure
The backup implementation spans three cooperating layers:

- Domain model layer — JSON schema and decode helpers for each backup payload (`AnnotationBackup`, `ReadingPositionBackup`, `BookBackup`, `SessionBackup`, `TranslationBackup`, `CompanionBackup`).
- Repository layer — `SettingsBackupRepository` that builds, stages, hashes, writes, previews, parses, validates, and applies archives.
- Encryption helper — `BackupEncryption`, a standalone password-based AES-256-GCM encoder used only for `connections.enc.json`.

```mermaid
graph TB
    subgraph "Domain models"
        DOM_ANN["AnnotationBackup.kt"]
        DOM_POS["ReadingPositionBackup.kt"]
        DOM_BOOK["BookBackup.kt"]
        DOM_SESS["SessionBackup.kt"]
        DOM_TRANS["TranslationBackup.kt"]
        DOM_COMP["CompanionBackup.kt"]
    end

    subgraph "Repository and encryption"
        REPO["SettingsBackupRepository.kt"]
        ENC["BackupEncryption.kt"]
        SETS["AppSettings.kt<br/>APP_BACKUP_TYPES / validate / apply"]
    end

    DOM_ANN --> REPO
    DOM_POS --> REPO
    DOM_BOOK --> REPO
    DOM_SESS --> REPO
    DOM_TRANS --> REPO
    DOM_COMP --> REPO
    REPO --> SETS
    REPO --> ENC
```

**Diagram sources **
- [SettingsBackupRepository.kt:480-560](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L480-L560)
- [SettingsBackupRepository.kt:1299-1442](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1299-L1442)
- [BackupEncryption.kt:1-64](file://app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt#L1-L64)

**Section sources**
- [SettingsBackupRepository.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1-L60)
- [SettingsBackupRepository.kt:1894-1943](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1894-L1943)

## Core Components
- `SettingsBackupRepository` owns the whole lifecycle: prepare → preview → save → inspect → restore. It enforces every size limit, formats the manifest with per-entry SHA-256 digests, and gates decryption of connections behind an exact parameter check.
- `BackupEncryption` is a sealed-off password-based KDF + GCM primitive. Its wire format carries `version`, `cipher`, `kdf`, `iterations`, `salt`, `nonce`, and Base64 `ciphertext`.
- Each domain decode function rejects unknown fields and out-of-range values early, returning descriptive reasons instead of throwing to the caller where appropriate.

**Section sources**
- [SettingsBackupRepository.kt:178-630](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L178-L630)
- [BackupEncryption.kt:12-64](file://app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt#L12-L64)

## Architecture Overview
A backup is a standard ZIP containing an allowlisted set of top-level entries whose existence depends on the archive format version. The most recent format is `FORMAT = 7`. Version changes add optional entries; the validator enforces that a given `format` value implies exactly the presence or absence of the corresponding entry.

```mermaid
flowchart TD
    Start([Start import]) --> ParseZip["Open ZIP<br/>read all entries into staging"]
    ParseZip --> Manifest{"manifest.json present?"}
    Manifest -- No --> FailInvalid["INVALID_ARCHIVE"]
    Manifest -- Yes --> CheckSize["Validate sizes:<br/>manifest, settings, fonts, books"]
    CheckSize --> SizeOk{"Within limits?"}
    SizeOk -- No --> FailTooLarge["TOO_LARGE"]
    SizeOk -- Yes --> CheckFormat["Check application == liseur<br/>and format in {1..7}"]
    CheckFormat --> FormatOk{"Known format?"}
    FormatOk -- No --> Unsupported["UNSUPPORTED_VERSION"]
    FormatOk -- Yes --> CheckEntries["Cross-check entry presence vs. format version"]
    CheckEntries --> EntriesOk{"Consistent?"}
    EntriesOk -- No --> FailInvalid
    EntriesOk -- Yes --> VerifyDigests["SHA-256 verify each listed path<br/>against staged entry"]
    VerifyDigests --> DigestOk{"All match?"}
    DigestOk -- No --> FailInvalid
    DigestOk -- Yes --> DecryptConn{"connections.enc.json present?"}
    DecryptConn -- Yes --> Decrypt["Decrypt with provided password<br/>validate parameters first"]
    Decrypt --> DecOk{"Decryption succeeds?"}
    DecOk -- No --> FailPassword["PASSWORD"]
    DecOk -- Yes --> ApplyDomains["Apply domains in order:<br/>fonts, annotations, positions,<br/>companion, translations, sessions,<br/>books and metadata overrides"]
    ApplyDomains --> Done([Restore complete])
```

**Diagram sources **
- [SettingsBackupRepository.kt:1299-1442](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1299-L1442)
- [SettingsBackupRepository.kt:861-890](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L861-L890)

## Detailed Component Analysis

### Archive Format Specification

#### Entry table
The ZIP contains these top-level entries when applicable. Optional entries appear only when their version gate is satisfied.

| Entry | Present when | Max bytes | Purpose |
|---|---|---|---|
| `manifest.json` | Always | `MAX_MANIFEST_BYTES` (1 MiB) | List of every other entry with `path`, `size`, `sha256`; optional `displayName` for fonts |
| `settings.json` | Always | `MAX_SETTINGS_BYTES` (1 MiB) | Application and reader settings subset defined by `APP_BACKUP_TYPES` / `READER_BACKUP_TYPES` |
| `annotations.json` | `format >= 2` | `MAX_READING_DATA_BYTES` (4 MiB) | Highlights, notes, bookmarks |
| `positions.json` | `format >= 3` | `MAX_POSITIONS_BYTES` (4 MiB) | Reading positions |
| `companion.json` | `format >= 4` | `MAX_COMPANION_BYTES` (16 MiB) | Companion recap data |
| `translations.json` | `format >= 6` | `TranslationBackupRepository.MAX_BYTES` | Saved translation rows |
| `sessions.json` | `format >= 7` | `MAX_SESSIONS_BYTES` (16 MiMiB) | Per-book reading sessions |
| `books.json` | `format >= 7` and at least one book | `MAX_BOOK_INDEX_BYTES` (2 MiB) | Index of distinct EPUBs carried alongside this archive |
| `books/<sha256>.epub` | `format >= 7` and at least one book | `MAX_BOOK_BYTES` (512 MiB) each; total ≤ 3 GiB; count ≤ 2000 | Content-addressed EPUB files |
| `metadata_overrides.json` | When cover overrides exist | `BookMetadataOverrideBackupRepository.MAX_JSON_BYTES` | Title/author/country overrides plus cover images under `metadata_covers/<sha256>.jpg` |
| `connections.enc.json` | Password-provided during preparation | `BackupEncryption.MAX_BYTES` (1 MiB) | Encrypted server account credentials |
| `fonts/*` | One entry per user font | `UserFontRepository.MAX_BYTES` each | User typefaces |

**Section sources**
- [SettingsBackupRepository.kt:480-560](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L480-L560)
- [SettingsBackupRepository.kt:1894-1935](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1894-L1935)

#### Manifest structure
The manifest root is a flat object with `format`, `application`, and `entries` array. Each element has `path`, `size`, `sha256`, and an optional `displayName` that is accepted only for paths prefixed with `fonts/`. During restoration, `manifest.json` is never read back for revalidation because its contents have already been verified against the staged entries; the restored archive is trusted once inspection passes. On export, the manifest is written after hashing so it describes exactly the bytes produced.

```mermaid
flowchart LR
    Root["manifest.json root"] --> F["format: integer"]
    Root --> A["application: \"liseur\""]
    Root --> E["entries: array"]
    E --> Item["{ path, size, sha256,<br/>displayName? }"]
```

**Diagram sources **
- [SettingsBackupRepository.kt:490-512](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L490-L512)
- [SettingsBackupRepository.kt:1399-1407](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1399-L1407)

#### Version compatibility matrix
The validator accepts `format` values 1 through the current `FORMAT` (7). For each older or newer threshold it asserts the exact expected entry presence. Archives missing a required entry, or carrying an unexpected one for their declared format, are rejected as `INVALID_ARCHIVE`.

| `format` | Required entry present? | Expected behavior |
|---|---|---|
| 1 | no `annotations`, no `positions`, no `companion`, no `translations`, no `sessions`, no `books` | Minimal settings-only archive |
| 2 | `annotations.json` must be present | Adds highlights/notes/bookmarks |
| 3 | `positions.json` must be present | Adds reading positions |
| 4 | `companion.json` must be present | Adds companion recaps |
| 5 | `connections.enc.json` must NOT be present | Connections not introduced yet; present ⇒ invalid |
| 6 | `translations.json` must NOT be present | Translations not introduced yet; present ⇒ invalid |
| 7 | `sessions.json` and/or `books.json` may be present | Adds sessions, books index, and content files |

**Section sources**
- [SettingsBackupRepository.kt:1323-1360](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1323-L1360)

#### Allowlist and path constraints
Only paths enumerated by `entryLimit(path)` are admitted. The repository derives the per-path limit from the known constants above, rejecting anything outside the allowlist before any parsing occurs. `fonts/` paths must use the digest-derived filename generated by `UserFont.fileNameFor`, and `books/` paths must match `${sha256}.epub`. Duplicate paths in the manifest cause immediate rejection.

**Section sources**
- [SettingsBackupRepository.kt:1399-1442](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1399-L1442)
- [SettingsBackupRepository.kt:1856-1862](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1856-L1862)

### Encryption of `connections.enc.json`
The accounts file is encrypted with AES-256-GCM using PBKDF2-HMAC-SHA256 with 600 000 iterations and a random 32-byte salt plus a random 12-byte nonce. A fixed 16-byte AAD tag `liseur-connections-v1` binds the ciphertext to this specific protocol revision. The JSON wrapper records `version`, `cipher`, `kdf`, `iterations`, `salt`, `nonce`, and `ciphertext`, all Base64-encoded. Validation rejects unsupported versions, iteration counts, ciphers, or key sizes before any derivation happens. Length checks enforce minimum sizes for salt, nonce, and ciphertext.

```mermaid
sequenceDiagram
    participant Prep as "SettingsBackupRepository.prepareExport"
    participant Enc as "BackupEncryption"
    participant Zip as "ZIP stream"

    Prep->>Enc: encrypt(plaintext, password)
    Enc->>Enc: derive key via PBKDF2-HMAC-SHA256<br/>salt=32B, nonce=12B, iterations=600000
    Enc-->>Prep: base64-json payload
    Prep->>Zip: writeEntry("connections.enc.json", payload)
```

**Diagram sources **
- [BackupEncryption.kt:12-64](file://app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt#L12-L64)
- [SettingsBackupRepository.kt:731-732](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L731-L732)

**Section sources**
- [BackupEncryption.kt:12-64](file://app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt#L12-L64)

### Backup Domains and Fields

#### Settings (`settings.json`)
Two namespaces are serialized: `app` and `reader`. The allowed keys come from `APP_BACKUP_TYPES` and `READER_BACKUP_TYPES`, both defined in `AppSettings.kt`. Restoration validates that only keys present in those maps are read (`validateBackupJson`) and then applies them (`applyBackupJson`). Any unrecognized key is dropped rather than overwriting live state. The setting count reported by the preview is derived from `countKeys(APP_BACKUP_TYPES)` and `countKeys(READER_BACKUP_TYPES)`.

**Section sources**
- [AppSettings.kt:839-873](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/AppSettings.kt#L839-L873)
- [AppSettings.kt:1578](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/AppSettings.kt#L1578)
- [SettingsBackupRepository.kt:1606-1607](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1606-L1607)
- [SettingsBackupRepository.kt:1714-1715](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1714-L1715)

#### Annotations (`annotations.json`)
Each annotation records `id`, `kind`, `locator`, `text`, `note`, `tint`, `chapter`, `position`, `progression`, `created_at`, `updated_at`, `note_created_at`, and `note_updated_at`. Matching to local books uses either `book_id` equality or an unambiguous title-and-author match. Incremental matching during restore uses the `updated_at` field: annotations whose `updated_at` is newer than the corresponding stored record win. The decoder returns `BackupContents.Unreadable(reason)` for every structural fault, so callers surface human-readable diagnostics.

**Section sources**
- [AnnotationBackup.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/AnnotationBackup.kt#L1-L200)

#### Reading positions (`positions.json`)
Records `book_id`, `title`, `author`, `locator`, `progression`, `read_at`, `coverage`, and `reading_status`. Progression and coverage are validated to finite ranges and legal wire names. Matching prefers `book_id`, otherwise an unambiguous title-plus-author match through `matchBackedUpReadingPosition`.

**Section sources**
- [ReadingPositionBackup.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingPositionBackup.kt#L1-L80)

#### Companion data (`companion.json`)
Companion recap entries are staged, hashed, and counted by `CompanionBackupRepository.writeContents`. No separate decode helper is required at the boundary; counting drives the preview report.

**Section sources**
- [SettingsBackupRepository.kt:373-374](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L373-L374)

#### Sessions (`sessions.json`)
Per-book sessions carry `started_at`, `ended_at`, `duration_ms`, `idle_ms`, `start_progression`, and `end_progression`. Decoding rejects negative durations, end-before-start ordering, and totals that would overflow SQLite/Kotlin arithmetic. Sessions are deduplicated during restore by book and start instant; sessions whose owning book is absent from the archive are kept under the archived URL. They count locally and appear in statistics but are never uploaded by liseur-sync.

**Section sources**
- [SessionBackup.kt:1-169](file://app/src/main/kotlin/com/chmouel/liseur/domain/SessionBackup.kt#L1-L169)

#### Translations (`translations.json`)
Parses token-by-token to avoid allocating the entire payload. Each book entry carries `book_id`, `title`, `author`, `source`, `target`, `identity`, `total`, `failed`, `rows`, and `failures`. Row keys are checked for uniqueness and capped length. Unknown fields anywhere in the tree raise immediately.

**Section sources**
- [TranslationBackup.kt:1-154](file://app/src/main/kotlin/com/chmouel/liseur/domain/TranslationBackup.kt#L1-L154)

#### Books (`books.json` + `books/<sha256>.epub`)
Introduced in format 7. `books.json` declares `book_id`, `title`, `author`, `sha256`, and `size` for each distinct EPUB. Matching is ordered: URL identity, existing content-addressed copy by `sha256`, then unambiguous title-and-author. Nothing is imported twice and no stored `books.url` is rewritten; positions, marks, sessions, recaps, and translations resolve archived URLs through an alias map. Sizes and counts are enforced: 512 MiB per book, 3 GiB total, 2000 files. Restores move staged files directly into `files/books/<sha256>.epub` without writing a second copy.

**Section sources**
- [BookBackup.kt:1-89](file://app/src/main/kotlin/com/chmouel/liseur/domain/BookBackup.kt#L1-L89)
- [0071-backups-carry-books-and-reading-sessions.md:1-62](file://docs/adr/0071-backups-carry-books-and-reading-sessions.md#L1-L62)

### The `changed-at` timestamp convention
`AnnotationBackup.kt` and siblings emit and consume `created_at` / `updated_at` fields rather than a global clock. The design rationale is documented in ADR 34: the later change wins, and the time belongs to the device that made the change, not the server. Annotate backups persist both creation and update times so that undoing a change still carries intent, and comparison during restore selects the newer side. Because timestamps are wall-clock values on the device, they can drift; the guardrails in this spec (non-negative longs, range checks, overflow checks, and format-version gates) keep bad clocks from poisoning a restore.

**Section sources**
- [0034-settings-travel-by-when-they-were-changed.md:1-189](file://docs/adr/0034-settings-travel-by-when-they-were-changed.md#L1-L189)
- [AnnotationBackup.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/AnnotationBackup.kt#L1-L200)

### Preview-before-apply flow
Before any irreversible mutation, inspection produces a `SettingsBackupPreview` describing what will change: setting count, font count, annotation count and matched book count, position count, companion recap count, connection inclusion flag, translation book count, book count, books already in the library, books needing import, estimated book bytes, session count, and metadata book count. The user confirms the preview before calling `restoreFromUri`. A second preview is computed at restore time because the archive may list different entries than initially prepared.

```mermaid
sequenceDiagram
    participant UI as "SettingsZipBackupUi"
    participant Repo as "SettingsBackupRepository"
    participant Storage as "DocumentsContract"

    UI->>Repo: getPreview(uri)
    Repo->>Storage: openInputStream(uri)
    Repo->>Repo: stage, hash, read, validate
    Repo-->>UI: SettingsBackupPreview
    UI->>UI: show confirmation dialog
    UI->>Repo: restoreFromUri(uri, password)
    Repo->>Repo: second-stage validation + apply domains
    Repo-->>UI: SettingsBackupRestoreResult
```

**Diagram sources **
- [SettingsBackupRepository.kt:490-560](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L490-L560)
- [SettingsBackupRepository.kt:1299-1442](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1299-L1442)

### Restore validation sequence
Validation proceeds in strict order. Each stage short-circuits with a specific failure reason so the caller can distinguish causes.

```mermaid
flowchart TD
    S(["Start restore"]) --> O["Open ZIP, enumerate entries"]
    O --> M["Require manifest.json"]
    M --> MS["Check manifest.size <= MAX_MANIFEST_BYTES<br/>settings.size <= MAX_SETTINGS_BYTES"]
    MS --> FS{"Fonts <= MAX_FONT_FILES?<br/>Books <= MAX_BOOK_FILES?"}
    FS -- No --> TL["TOO_LARGE"]
    FS -- Yes --> MF["Parse manifest, require application=liseur"]
    MF --> V{"format in {1..7}?"}
    V -- No --> UV["UNSUPPORTED_VERSION"]
    V -- Yes --> GE["Gate entries on format version"]
    GE --> DG["SHA-256 verify every listed path<br/>against staged entry"]
    DG --> DK{"Digests OK?"}
    DK -- No --> IA["INVALID_ARCHIVE"]
    DK -- Yes --> CONN{"Has connections.enc.json?"}
    CONN -- Yes --> DV["Validate parameters (version, kdf, cipher,<br/>salt, nonce, ciphertext sizes)"]
    DV -- Bad --> PW["PASSWORD"]
    DV -- Good --> DE["decrypt(...)"]
    DE -- Fail --> PW
    DE -- Ok --> AP["Apply fonts, annotations, positions,<br/>companion, translations, sessions, books"]
    AP --> R(["Restored / PartiallyRestored"])
```

**Diagram sources **
- [SettingsBackupRepository.kt:1299-1442](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1299-L1442)
- [SettingsBackupRepository.kt:731-732](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L731-L732)
- [SettingsBackupRepository.kt:861-890](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L861-L890)

### Worked example: export and restore
1. The user opens the backup screen and selects **Export**. `prepareExport` runs the hashing pass: settings, fonts, annotations, positions, companion data, translations, sessions, and optional books index. Only the manifest lists book bytes; the bytes themselves join the archive only at the final `save` call, so canceling a picker costs nothing.
2. Inspection reports counts via `SettingsBackupPreview`. If `includesConnections` is true, a passphrase prompt is shown before the ZIP is saved; the encrypted payload is written as `connections.enc.json`.
3. On the target device, the user opens the same archive. `getPreview` performs the inspection and asks for confirmation. The user confirms, supplies the passphrase if the archive contains `connections.enc.json`, and calls the restore path.
4. Validation parses the manifest, verifies each SHA-256 digest, decrypts connections if present, then applies domains in a fixed order. Successful completion returns `Restored` with per-domain counters; a failed domain can return `PartiallyRestored` so earlier applications remain visible to the user.

```mermaid
sequenceDiagram
    participant Src as "Source device"
    participant Dst as "Destination device"

    Src->>Src: prepareExport()
    Src-->>User: SettingsBackupPreview
    Src->>Src: save() -> zip(manifest, settings,<br/>annotations, positions, companion,<br/>translations?, sessions?, books?)
    Dst->>Dst: getPreview()
    Dst-->>User: confirm + passphrase if needed
    Dst->>Dst: restoreFromUri()
    Dst->>Dst: validate manifest, SHA-256, decrypt connections
    Dst->>Dst: apply domains in order
    Dst-->>User: Restored / PartiallyRestored
```

**Diagram sources **
- [SettingsBackupRepository.kt:480-560](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L480-L560)
- [SettingsBackupRepository.kt:1299-1442](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1299-L1442)

### Recovery from a partially applied restore
If a failure occurs after some domains were successfully applied, the restore returns `PartiallyRestored(liseurSyncNeedsPairing)`. Earlier domains are left intact, so the device is not left in a worse state than before. The `liseurSyncNeedsPairing` flag tells the caller whether paired remote accounts need re-pairing because an archive replaced them. The user can inspect the preview again on the source device to produce a fresh archive covering only the remaining domains, or retry the same archive once the failing component is available.

**Section sources**
- [SettingsBackupRepository.kt:861-890](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L861-L890)
- [SettingsBackupRepository.kt:1299-1442](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1299-L1442)

## Dependency Analysis

```mermaid
graph LR
    REPO["SettingsBackupRepository"] --> ANN["AnnotationBackupRepository"]
    REPO --> POS["ReadingPositionBackupRepository"]
    REPO --> COMP["CompanionBackupRepository"]
    REPO --> TR["TranslationBackupRepository"]
    REPO --> SESS["ReadingSessionBackupRepository"]
    REPO --> BOOK["BookBackupRepository"]
    REPO --> SETS["AppSettingsRepository"]
    REPO --> FONT["UserFontRepository"]
    REPO --> ENC["BackupEncryption"]
    ANN --> DOMANN["domain.AnnotationBackup"]
    POS --> DOMPOS["domain.ReadingPositionBackup"]
    BOOK --> DOMBOOK["domain.BookBackup"]
    SESS --> DOMSESS["domain.SessionBackup"]
    TR --> DOMTRANS["domain.TranslationBackup"]
```

**Diagram sources **
- [SettingsBackupRepository.kt:178-215](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L178-L215)

**Section sources**
- [SettingsBackupRepository.kt:178-215](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L178-L215)

## Performance Considerations
- Export streams EPUB bytes directly to the chosen document handle instead of buffering the full archive in cache. Only non-book entries occupy the temporary ZIP, which keeps cancellation cost near zero.
- Inspect stages only the books the library does not already have, respecting `CACHE_HEADROOM_BYTES` (128 MiB). This avoids holding gigabytes in RAM while reporting accurate import costs.
- Translation decoding uses streaming `JsonReader` and never allocates the whole text.
- All large reads go through `withContext(Dispatchers.IO)` and honor coroutine cancellation via `ensureActive`.
- Limits cap the archive below 4 GiB so no ZIP64 is required and the result fits FAT32 media: 512 MiB per book, 3 GiB of books, 2000 files. Anything larger is refused as `TOO_LARGE` rather than silently trimmed.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

| Symptom | Likely cause | Resolution |
|---|---|---|
| `INVALID_ARCHIVE` | Missing manifest, malformed JSON, duplicate path, unknown entry path, size out of range, digest mismatch, or format-version/gate mismatch | Re-export from the same build that created it; do not hand-edit entries |
| `UNSUPPORTED_VERSION` | Archive `format` outside `{1,2,3,4,5,6,7}` | Upgrade the app or re-export from a compatible build |
| `TOO_LARGE` | Manifest, settings, fonts, books count, or total archive exceeded limits | Reduce fonts, drop books, or split the archive |
| `PASSWORD` | Wrong passphrase, tampered `connections.enc.json`, unsupported cipher/iteration/key-size | Re-enter the passphrase; re-export to regenerate the encrypted file |
| `UNREADABLE_CREDENTIAL` | A saved account credential cannot be decoded on this device | Re-pair the server account manually |
| Annotation not restored | Book identity mismatch or stale `updated_at` | Ensure the same book is present; matching prefers `book_id`, then unambiguous title-and-author |
| Book not imported | No direct URL/content-address match and ambiguous title | Remove duplicates or supply a uniquely-titled edition |

**Section sources**
- [SettingsBackupRepository.kt:1323-1442](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1323-L1442)
- [BackupEncryption.kt:34-58](file://app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt#L34-L58)
- [0071-backups-carry-books-and-reading-sessions.md:1-62](file://docs/adr/0071-backups-carry-books-and-reading-sessions.md#L1-L62)

## Conclusion
The backup format is deliberately strict: every file is discoverable through a SHA-256-backed manifest, every entry is constrained by an explicit size budget and an allowlisted path set, and every version gate pins exactly which payloads may appear. Accounts stay off the clear-text path behind AES-256-GCM authenticated encryption. Domain-specific decoders reject unknown fields and out-of-range values up front, and restore validation follows a fixed, deterministic order so failures are diagnostic and recoverable. The preview-first contract guarantees that a user always knows what will change before anything is mutated.

## Appendices

### Appendix A: Constants summary
| Constant | Value | Meaning |
|---|---|---|
| `FORMAT` | 7 | Current archive format number |
| `MAX_TOTAL_BYTES` | sum of all entry ceilings | Hard upper bound for the archive |
| `MAX_MANIFEST_BYTES` | 1 MiB | Limit for `manifest.json` |
| `MAX_SETTINGS_BYTES` | 1 MiB | Limit for `settings.json` |
| `MAX_READING_DATA_BYTES` | 4 MiB | Limit for annotations and positions |
| `MAX_COMPANION_BYTES` | 16 MiB | Limit for `companion.json` |
| `MAX_SESSIONS_BYTES` | 16 MiB | Limit for `sessions.json` |
| `MAX_BOOK_INDEX_BYTES` | 2 MiB | Limit for `books.json` |
| `MAX_BOOK_BYTES` | 512 MiB | Per-EPUB ceiling |
| `MAX_BOOKS_TOTAL_BYTES` | 3 GiB | Aggregate book byte ceiling |
| `MAX_BOOK_FILES` | 2000 | Distinct EPUB ceiling |
| `BackupEncryption.MAX_BYTES` | 1 MiB | Connection payload ceiling |

**Section sources**
- [SettingsBackupRepository.kt:1910-1935](file://app/src/main/kotlin/com/chmouel/liseur/data/library/SettingsBackupRepository.kt#L1910-L1935)
- [BackupEncryption.kt:17-17](file://app/src/main/kotlin/com/chmouel/liseur/data/library/BackupEncryption.kt#L17-L17)

### Appendix B: ADR references
- **ADR 34 – Settings travel by when they were changed.** Explains why each setting carries a change timestamp recorded on the device, how the baseline decides which side wins, and why timestamps are advisory and capped at now when sent. Superseded in effect by ADR 41 but remains the basis for the `created_at`/`updated_at` convention used by `AnnotationBackup.kt` and peers.
- **ADR 71 – Backups carry books and reading sessions.** Records why format 7 adds optional `sessions.json` and `books.json` with content-addressed EPUBs, the matching order, the per-archive size floor keeping the result under 4 GiB, and the fact that restored sessions count locally but are never uploaded.

**Section sources**
- [0034-settings-travel-by-when-they-were-changed.md:1-189](file://docs/adr/0034-settings-travel-by-when-they-were-changed.md#L1-L189)
- [0071-backups-carry-books-and-reading-sessions.md:1-62](file://docs/adr/0071-backups-carry-books-and-reading-sessions.md#L1-L62)