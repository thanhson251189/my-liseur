# Model Store, Files & Download Service

<cite>
**Referenced Files in This Document**
- [MoxhiModelFiles.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt)
- [MoxhiModelStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt)
- [MoxhiDownloadService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDownloadService.kt)
- [MoxhiTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt)
- [MoxhiPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt)
- [moxhimt.md](file://docs/fork/moxhimt.md)
- [Moxhi60Check.java](file://hack/reproducer/moxhi60check/Moxhi60Check.java)
- [MoxhiModelStoreTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStoreTest.kt)
- [MoxhiModelFilesTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFilesTest.kt)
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
This document describes how MoxhiMT model packages are described, committed, downloaded, validated, and installed under the Android app. It focuses on:

- Four selectable MoxhiMT model families.
- Pinned commit and per-file `sha256`/size signatures.
- Directory layout under `noBackupFilesDir/mymoxhimt/<model-60|model-30|model-hachimi30|model-hachimi60>/`.
- `.meta` record format and legacy `etag` compatibility.
- Startup migrations: removal of the old `fp32` directory and renaming an old single-set `model` directory into `model-60`.
- The atomic staging workflow in `downloadMissing`, including size check, SHA-256 validation, backup/rollback, orphan cleanup, resume after process death, and the WakeLock timeout.
- Remote drift detection for newer commits and why automatic download is intentionally rejected.
- Cross-references to configuration persistence and inference graph resolution by role rather than filename.
- Concrete exercises: adding a fifth model family, changing a revision and its signature table, and simulating a checksum mismatch.

## Project Structure
The model subsystem lives entirely in `app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/`:

- `MoxhiModelFiles.kt` declares `MoxhiModelSet`, per-model `MoxhiModelFile` records, downloaded version metadata, and lookup helpers such as `encoderOf` and `decoderOf`.
- `MoxhiModelStore.kt` owns one model family on disk, downloads missing files atomically, checks remote drift, and converts staged bytes into the active model.
- `MoxhiDownloadService.kt` promotes the long-running background download into a `dataSync` foreground service and holds a timed partial WakeLock so Android 15 does not evict it.
- `MoxhiTranslationService.kt` consumes `encoderOf`/`decoderOf` to open ONNX graphs and reports the running encoder digest as part of translation state.
- `MoxhiPreferences.kt` persists the selected model family so settings survive process restarts.
- `hack/reproducer/moxhi60check/Moxhi60Check.java` is the PC-side verifier used before any commit pin is accepted.
- `docs/fork/moxhimt.md` records the four families, their sizes, source repositories, committed revisions, byte-level digests, directory layout, migration rules, and drift policy.

```mermaid
graph TB
    Preferences["MoxhiPreferences<br/>persists modelChoice"] --> Store["MoxhiModelStore<br/>one-time download + rename"]
    Store --> Files["MoxhiModelFiles<br/>four sets, encoderOf / decoderOf"]
    Files --> Translation["MoxhiTranslationService<br/>loads encoder & decoder graphs"]
    Store --> Updates["MoxhiUpdates<br/>GET tree/main?recursive=true"]
    Store --> Disk["noBackupFilesDir/mymoxhimt/<family>/"]
    Disk --> Meta[".meta record<br/>size + sha256"]
    Service["MoxhiDownloadService<br/>foreground + WakeLock"] --> Store
```

**Diagram sources**
- [MoxhiModelFiles.kt:24-44](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L24-L44)
- [MoxhiModelFiles.kt:165-205](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L165-L205)
- [MoxhiModelStore.kt:21-110](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L21-L110)
- [MoxhiModelStore.kt:112-198](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L112-L198)
- [MoxhiDownloadService.kt:24-120](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDownloadService.kt#L24-L120)
- [MoxhiTranslationService.kt:487-492](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L487-L492)

**Section sources**
- [moxhimt.md:11-55](file://docs/fork/moxhimt.md#L11-L55)
- [MoxhiModelFiles.kt:1-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L1-L216)
- [MoxhiModelStore.kt:1-379](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L1-L379)
- [MoxhiDownloadService.kt:1-226](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDownloadService.kt#L1-L226)

## Core Components
The subsystem has three cooperating layers:

| Layer | Responsibility | Important types |
|---|---|---|
| Declaration layer | Describes each model family, repo, pinned commit, expected filename, `sha256`, and size. Provides role-based accessors for ONNX graphs and tokenizer files. | `MoxhiModelSet`, `MoxhiModelFile`, `MoxhiDownloadedVersion`, `MoxhiModelFiles`, `MoxhiChecksumMismatch`, `MoxhiUpdates` |
| Storage layer | Resolves the correct directory, stores `.meta`, detects whether pinned bytes are present, removes stale files, and runs the complete one-shot download. | `MoxhiModelStore` |
| Runtime layer | Runs the long-lived download while the UI is absent, posts progress notifications, requests a partial `WakeLock`, and cancels safely on timeout or explicit user action. | `MoxhiDownloadService` |

The key invariant is safety-first storage: nothing verified against the committed signature ever replaces a usable previous model during a failed swap, and no half-written file survives a process crash across subsequent launches.

**Section sources**
- [MoxhiModelFiles.kt:24-80](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L24-L80)
- [MoxhiModelFiles.kt:160-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L160-L216)
- [MoxhiModelStore.kt:21-56](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L21-L56)
- [MoxhiDownloadService.kt:24-107](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDownloadService.kt#L24-L107)

## Architecture Overview
Model installation is split into three phases.

1. **Discovery.** The caller reads the chosen model family from persisted preferences. `MoxhiModelFiles.filesFor(set)` produces an ordered list of downloadable records. `needsDownload` is cheap and works offline because it compares only local `.meta` and file length.
2. **Verification.** `downloadMissing` downloads every missing file into `staging/`. Each file is checked by declared length and verified by SHA-256. A mismatch throws `MoxhiChecksumMismatch` instead of installing unverified bytes.
3. **Atomic install.** Only when all required files are whole does the code move existing files to `.bak`, write each new meta to `.meta.part`, atomically rename both, then remove backups. Any failure inside that block deletes newly installed files and restores backups; `.meta.part` leftovers are cleaned up by the next call.

```mermaid
flowchart TD
    Start["Start downloadMissing"] --> Migrate["Run migrateLegacyFolders once"]
    Migrate --> CleanOrphans["Delete orphan .bak and .meta.part"]
    CleanOrphans --> MakeStaging["Create staging directory"]
    MakeStaging --> Missing{"Any missing?"}
    Missing -->|No| Swap["Swap into root"]
    Missing -->|Yes| Stage["Download into staging/<fileName>"]
    Stage --> LengthOK{"Declared size matches?"}
    LengthOK -->|No| Drop["Drop staged file"]
    LengthOK -->|Yes| Digest{"SHA-256 equals pin?"}
    Digest -->|No| Mismatch["Throw MoxhiChecksumMismatch"]
    Digest -->|Yes| More["Repeat until all required files pass"]
    More --> Stage
    Stage --> Swap
    Swap --> BackupOld["Rename existing file to .bak and .meta to .meta.bak"]
    BackupOld --> WritePart["Write new content and .meta to .meta.part"]
    WritePart --> RenameRoot["renameTo(.meta) then final .meta"]
    RenameRoot --> RemoveBaks["Delete .bak and .meta.bak"]
    RemoveBaks --> CleanupStaging["Delete staging/"]
    Drop --> End(["Exit without touching original model"])
    Mismatch --> End
    CleanupStaging --> End(["Active model replaced atomically"])
```

**Diagram sources**
- [MoxhiModelStore.kt:112-198](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L112-L198)
- [MoxhiModelStore.kt:200-251](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L200-L251)
- [MoxhiModelStore.kt:253-334](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L253-L334)
- [MoxhiModelStore.kt:336-372](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L336-L372)

## Detailed Component Analysis

### Model Families in MoxhiModelSet
Each family defines:

| Family | Folder | Source repository | Pinned revision | Approximate package size | Notes |
|---|---|---|---|---|---|
| `MOXHI60` | `model-60` | `yennguyen45/moxhimt-60-web` | `907cfd51a52aaaac6323fa8bd749aeb00020c2f3` | ~87 MB int8 | Current default; strongest tested export. |
| `MOXHI30` | `model-30` | `DanVP/MoxhiMT-30-onnx` | `d075b5cf2fbde5a458577bcb7eb16878456374ba` | ~234 MB FP32 | Original fork model; largest package. |
| `HACHIMI30` | `model-hachimi30` | `DanVP/HachimiMT-30-zh-vi-onnx` | `119842e40220585a54f943ca494ddfc89edf0df5` | ~57 MB int8 | Smallest and fastest tested family. |
| `HACHIMI60` | `model-hachimi60` | `DungxND/HachimiMT-60-QT-ONNX` | `aeffd97762af7268082d88b58995929b7375d08d` | ~150 MB fp16 | Community favorite; trimmed output vocabulary; split decoder graph. |

All families share a 24,000-entry tokenization scheme. `HACHIMI60` borrows `tokenizer.json` from the `MOXHI60` repository because the two files are byte-identical; all four files for that family come from `fp16/`, including the optional `trim_meta.json`.

```mermaid
classDiagram
    class MoxhiModelSet {
        +String folder
        +String repo
        +String revision
        +Int beamWidth
        +Int gen
    }
    class MoxhiModelFile {
        +String repo
        +String revision
        +String path
        +String sha256
        +Long size
        +String fileName
        +String url
        +isWhole(stored, diskBytes) Boolean
    }
    class MoxhiDownloadedVersion {
        +Long size
        +String sha256
        +encode() String
        +parse(text) MoxhiDownloadedVersion
    }
    class MoxhiModelFiles {
        +filesFor(set) List~MoxhiModelFile~
        +encoderOf(set) MoxhiModelFile
        +decoderOf(set) MoxhiModelFile
        +configOf(set) MoxhiModelFile
        +tokenizerOf(set) MoxhiModelFile
        +trimMetaOf(set) MoxhiModelFile
    }
    MoxhiModelFiles --> MoxhiModelSet : "describes"
    MoxhiModelFiles --> MoxhiModelFile : "creates"
    MoxhiModelStore --> MoxhiModelFile : "validates"
    MoxhiModelStore --> MoxhiDownloadedVersion : "persists"
```

**Diagram sources**
- [MoxhiModelFiles.kt:24-44](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L24-L44)
- [MoxhiModelFiles.kt:63-159](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L63-L159)
- [MoxhiModelFiles.kt:161-205](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L161-L205)
- [MoxhiModelStore.kt:21-56](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L21-L56)

**Section sources**
- [MoxhiModelFiles.kt:24-80](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L24-L80)
- [MoxhiModelFiles.kt:118-205](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L118-L205)
- [moxhimt.md:18-55](file://docs/fork/moxhimt.md#L18-L55)

#### Why commits are pinned
`MoxhiModelSet.revision` is the exact commit reviewed by the author’s sample sentence, not `main`. That commit is used as the Hugging Face resolve URL prefix for every file. Keeping branches means a later upload could silently change graph inputs, tokenizer merges, output columns, or binary payload — breaking an already-working device build. Because each file also carries `sha256` and `size`, a different remote commit produces either a different digest (for LFS files) or a different length (for ordinary git files), causing drift detection to report the discrepancy without downloading anything.

A newer remote commit therefore reaches phones only after a deliberate code change re-runs the verification harness and updates both `revision` and its signature tables.

**Section sources**
- [MoxhiModelFiles.kt:24-44](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L24-L44)
- [MoxhiModelFiles.kt:81-97](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L81-L97)
- [moxhimt.md:39-50](file://docs/fork/moxhimt.md#L39-L50)

#### Graph role resolution
Callers must never assume that `onnx/decoder_model_merged.onnx` exists everywhere. `HACHIMI30` and `MOXHI30` use merged decoders ending in `merged_quantized` or `merged`, whereas `HACHIMI60` ships `fp16/decoder_model.onnx`. Similarly, quantized encoder files differ between families. `MoxhiModelFiles.encoderOf` and `decoderOf` select each graph by scanning filename keywords, and `configOf`/`tokenizerOf`/`trimMetaOf` do the same for configuration data. `MoxhiTranslationService` uses these roles to obtain `encoderFile` and `decoderFile`, avoiding literal names throughout inference.

**Section sources**
- [MoxhiModelFiles.kt:165-205](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L165-L205)
- [MoxhiTranslationService.kt:487-492](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L487-L492)

### Directory Layout and Migration Rules
After successful installation, one family occupies:

```text
<noBackupFilesDir>/mymoxhimt/
└── <model-60|model-30|model-hachimi30|model-hachimi60>/
    ├── config.json
    ├── tokenizer.json            // except HACHIMI60, which borrows MOXHI60's copy
    ├── onnx/encoder_model*.onnx
    ├── onnx/decoder_model*_onnx   // or fp16/decoder_model.onnx for HACHIMI60
    ├── fp16/trim_meta.json       // HACHIMI60 only
    ├── *.meta
    ├── staging/                  // temporary, deleted after install
    └── *.bak, *.meta.bak         // rollback copies while swapping
```

Key characteristics:

- `noBackupFilesDir` keeps the ~87–234 MB model out of normal backup quotas.
- Every model family is isolated under its own folder, so switching families is instant once both are downloaded.
- On first launch, `migrateLegacyFolders()` performs two one-time operations:
  1. Delete the deprecated `fp32` directory left by older installations.
  2. If the caller wants `MOXHI60`, rename an existing top-level `model` directory into `model-60`; otherwise leave it untouched.
- `staging/` contains only files whose names belong to currently missing entries. Orphaned filenames leftover from a previous interrupted run are deleted before a new download starts.

**Section sources**
- [MoxhiModelStore.kt:43-65](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L43-L65)
- [MoxhiModelFiles.kt:118-205](file://app/src/main/kook/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L118-L205)
- [moxhimt.md:56-70](file://docs/fork/moxhimt.md#L56-L70)

### .meta Record Format
Each downloaded file has a sidecar `.meta` file with one key/value pair per line. New records carry:

```text
size=<decimal bytes>
sha256=<lowercase hex digest>
```

The parser ignores unknown keys, which preserves backward compatibility with earlier app versions that wrote an `etag` field. A valid record requires both `size` and a non-blank `sha256`. During `isDownloaded`, `isWhole` succeeds only when the stored digest matches the committed signature AND the current file length matches the declared size. A truncated, rotated, pre-pinning, or manually edited file therefore always counts as missing and is refetched rather than reused.

**Section sources**
- [MoxhiModelFiles.kt:103-159](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L103-L159)
- [MoxhiModelStore.kt:67-86](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L67-L86)

### Atomic Staging Workflow in downloadMissing
The sequence below is the heart of reliability. It deliberately avoids any mutation of the live model set until every required file passes integrity checks.

```mermaid
sequenceDiagram
    participant Caller as "Caller"
    participant Store as "MoxhiModelStore"
    participant Net as "OkHttp / Hugging Face"
    participant FS as "Filesystem"

    Caller->>Store: downloadMissing(onProgress)
    Store->>FS: migrateLegacyFolders()
    Store->>FS: delete .bak/.meta.part orphans
    Store->>FS: mkdir staging/
    loop Each missing file
        Store->>FS: reuseVerifiedStaged(target)
        alt Cached staged file still validates
            Store->>Store: record completed version
        else Must fetch
            Store->>Net: GET resolve/<commit>/<path> (Range if possible)
            Net-->>Store: bytes into target
            Store->>Store: SHA-256 == pinned sha256?
            alt Mismatch
                Store-->>Caller: throw MoxhiChecksumMismatch
            else Match
                Store->>Store: mark ready for swap
            end
        end
    end
    Store->>FS: backup existing file -> .bak
    Store->>FS: backup existing .meta -> .meta.bak
    Store->>FS: rename staged content to live file
    Store->>FS: write .meta.part then renameTo(.meta)
    Store->>FS: delete .bak/.meta.bak
    Store->>FS: delete staging/
    Store-->>Caller: installation succeeded
```

Important behaviors include:

- Partial staged bytes can be resumed using HTTP `Range`. A server reply with `416 Range not satisfiable`, unexpected `Content-Range`, or a mismatched total drops the staged file and retries cleanly.
- After up to three attempts, the last `IOException` or `MoxhiChecksumMismatch` is thrown without touching previously installed model files.
- Successful swaps back up both the data file and its `.meta`. `.meta` is written through `.meta.part` before being renamed into place; `.meta.part` leftovers are removed during the try/catch cleanup path or the next startup.
- If renaming fails, fallback copy+delete logic ensures progress toward the intended layout while keeping errors visible for debugging.
- Cancellation propagates without leaving `.meta.part`; the catch-all cleanup removes them, protecting against a killed long download.

**Diagram sources**
- [MoxhiModelStore.kt:112-198](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L112-L198)
- [MoxhiModelStore.kt:200-251](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L200-L251)
- [MoxhiModelStore.kt:253-334](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L253-L334)

**Section sources**
- [MoxhiModelStore.kt:112-198](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L112-L198)
- [MoxhiModelStore.kt:253-334](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L253-L334)

### WakeLock Timeout and Background Downloads
`MoxhiDownloadService` runs model downloads as a `dataSync` foreground service so they continue when the app leaves the foreground or the screen turns off. Its lifecycle contract is:

| Concern | Implementation |
|---|---|
| Foreground promotion | Creates a low-importance notification channel and promotes the service into `startForeground(... FOREGROUND_SERVICE_TYPE_DATA_SYNC ...)`. |
| Progress | Emits at most once every 500 ms when the collectable download state is `Running`. |
| Cancellation | An explicit cancel clears the observation job and forwards `cancelDownload(clearStaging = true)`; on timeout it calls `clearStaging = false` so partially staged bytes remain available for resume. |
| WakeLock | Acquires `PARTIAL_WAKE_LOCK` with reference counting disabled and holds it for `WAKE_LOCK_TIMEOUT_MS`, matching Android 15's maximum `dataSync` duration. |
| Lifetime | Cancels its coroutine scope on destruction and releases the WakeLock in both `onDestroy` and the observer's finally block. |

The six-hour `WAKE_LOCK_TIMEOUT_MS` matters because Android 15 may revoke long data-sync services earlier than expected. Holding the lock prevents immediate CPU eviction; calling `onTimeout(startId, type)` triggers a graceful cancellation that retains staging so a fresh launch does not restart from zero.

**Section sources**
- [MoxhiDownloadService.kt:24-120](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDownloadService.kt#L24-L120)
- [MoxhiDownloadService.kt:122-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDownloadService.kt#L122-L200)

### Drift Detection: MoxhiUpdates.drifted
`repoDrift()` asks `https://huggingface.co/api/models/<repo>/tree/main?recursive=true`. That endpoint returns a small JSON array describing files on `main`. For each entry with `type === "file"`, the comparator:

1. Looks up the entry by path.
2. If `lfs.oid` is present, compares it directly against the committed `sha256`.
3. Otherwise compares the git-tracked file `size`.
4. Treats a missing entry or any differing value as a drift signal.

If network access fails, the result is `null`, meaning “cannot determine”, not “no change”. Crucially, the API returns a redirect to the CDN but carries no secret, so following redirects is safe; the client closes the response body immediately after reading the tree.

The comparison only reports that another commit exists. It does **not** trigger an automatic download. A new commit must be exercised against the author’s sample sentence with `hack/reproducer/moxhi60check`, approved, pinned in `MoxhiModelSet.revision`, updated with a signed `MoxhiModelFiles` table, and delivered to users through a release.

The earlier strategy of calling `HEAD /resolve/…` per file returned `404` from Hugging Face and never reported meaningful drift. The recursive tree endpoint was adopted because it is cheaper and actually returns usable metadata.

```mermaid
flowchart TD
    Start["MoxhiModelStore.repoDrift()"] --> Request["GET tree/main?recursive=true"]
    Request --> Success{"Response success?"}
    Success -->|No| NullReturn["Return null: cannot determine"]
    Success -->|Yes| Read["Read at most 512 KB"]
    Read --> Parse["Parse file entries by path"]
    Parse --> Compare{"Any file differs?"}
    Compare -->|LFS oid != sha256| DriftTrue["Return true"]
    Compare -->|Git size != size| DriftTrue
    Compare -->|Same| DriftFalse["Return false"]
    Compare -->|Entry missing| DriftTrue
```

**Diagram sources**
- [MoxhiModelStore.kt:112-155](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L112-L155)
- [MoxhiModelFiles.kt:161-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L161-L216)

**Section sources**
- [MoxhiModelStore.kt:112-155](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L112-L155)
- [MoxhiModelFiles.kt:193-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L193-L216)
- [moxhimt.md:71-84](file://docs/fork/moxhimt.md#L71-L84)

### Relationship to Configuration and Inference

- **Configuration.** Users persist their chosen model through `MoxhiPreferences.modelChoice`. This preference selects the `MoxhiModelSet` passed into `MoxhiModelStore`, and therefore the folder, repository, pinned commit, and signed file table.
- **Inference.** `MoxhiTranslationService` obtains encoder and decoder files through `MoxhiModelFiles.encoderOf(set)` and `decoderOf(set)`. It also stores the encoder digest in its state so logs and diagnostics reflect the exact variant loaded. Literal filenames such as `decoder_model_merged.onnx` never reach the translator.

```mermaid
sequenceDiagram
    participant UI as "Reader UI"
    participant Pref as "MoxhiPreferences"
    participant Store as "MoxhiModelStore"
    participant FileApi as "MoxhiModelFiles"
    participant Trans as "MoxhiTranslationService"

    UI->>Pref: read modelChoice
    UI->>Store: downloadMissing()
    Store->>FileApi: filesFor(modelChoice)
    Note over Store: stage and validate files
    UI->>Trans: begin translation
    Trans->>FileApi: encoderOf(modelChoice)
    Trans->>FileApi: decoderOf(modelChoice)
    Trans->>Trans: load graphs and track encoder digest
    Trans-->>UI: translation state with model version
```

**Diagram sources**
- [MoxhiPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt)
- [MoxhiTranslationService.kt:129](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L129)
- [MoxhiTranslationService.kt:462](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L462)
- [MoxhiTranslationService.kt:487-492](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L487-L492)

**Section sources**
- [MoxhiPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt)
- [MoxhiTranslationService.kt:129](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L129)
- [MoxhiTranslationService.kt:462](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L462)
- [MoxhiTranslationService.kt:487-492](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L487-L492)

### Practical Exercise Examples

#### Add a fifth model family
1. Extend `MoxhiModelSet` with a new enum constant supplying:
   - A stable folder name, e.g. `model-family-five`.
   - The upstream Hugging Face owner/name.
   - A pinned commit discovered with `hack/reproducer/moxhi60check`.
   - Decoding behavior such as `beamWidth` and `gen`.
2. Add that family's `config.json`, tokenizer, encoder, decoder, and any optional files to `MoxhiModelFiles.filesFor`, using committed `sha256` and byte lengths.
3. Verify graph input/output names and tokenizer properties with `Moxhi60Check` before committing.
4. Ensure the application code references the family through `encoderOf`/`decoderOf`, never by assuming a filename pattern already seen in other families.
5. Confirm that the model remains outside `noBackupFilesDir` except for its own `mymoxhimt/<folder>` subdirectory.

#### Change a pinned revision and SHA table
1. Fetch the new repository state locally.
2. Run the verifier against the proposed encoder, decoder, tokenizer, and any configuration metadata.
3. Confirm that every changed file now has a different `sha256`, or that unchanged files retain the same commit-signed digest.
4. Update `MoxhiModelSet.revision` and the corresponding row of `MoxhiModelFiles`.
5. Do not ship a new commit merely because `drifted` returns true; require manual verification through `hack/reproducer/moxhi60check`.

#### Simulate a checksum mismatch
Renaming a downloaded model file does not reproduce a digest mismatch on its own, because `isWhole` compares the remaining file's actual bytes to `sha256` and `size`. To simulate a real failure:

1. Locate `<noBackupFilesDir>/mymoxhimt/<family>/onnx/<encoder-or-decoder>.onnx`.
2. Append one byte to that file, preserving its original content.
3. Clear or overwrite its `.meta`, or make the file length no longer equal the recorded `size`.
4. Call `isDownloaded` again. `isWhole` fails because either the digest no longer matches or the size differs, so `needsDownload` becomes true.
5. Next `downloadMissing` downloads into `staging/` and throws `MoxhiChecksumMismatch` if the freshly downloaded bytes still disagree with the committed signature. The original model is never replaced.

**Section sources**
- [MoxhiModelFiles.kt:63-97](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L63-L97)
- [MoxhiModelFiles.kt:118-191](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L118-L191)
- [MoxhiModelStore.kt:67-86](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L67-L86)
- [MoxhiModelStore.kt:253-334](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L253-L334)
- [Moxhi60Check.java:14-61](file://hack/reproducer/moxhi60check/Moxhi60Check.java#L14-L61)

## Dependency Analysis
The subsystem has shallow runtime coupling and strong internal cohesion:

```mermaid
graph TB
    MoxhiModelFiles["MoxhiModelFiles"] --> Store["MoxhiModelStore"]
    Store --> Network["OkHttpClient"]
    Store --> Updates["MoxhiUpdates"]
    MoxhiDownloadService --> Store
    MoxhiDownloadService --> Android["Android Service API"]
    Store --> MoxhiModelSet["MoxhiModelSet constants"]
    Translation["MoxhiTranslationService"] --> MoxhiModelFiles
    MoxhiPreferences["MoxhiPreferences"] --> Store
```

Observations:

- `MoxhiModelFiles` is leaf-only: it contains no filesystem access beyond file metadata computation performed by callers.
- `MoxhiModelStore` couples to `OkHttpClient`, `File`, and `java.security.MessageDigest`; these are necessary for staging, resumable download, and verification.
- `MoxhiUpdates.drifted` depends only on a parsed JSON array; network I/O stays in `MoxhiModelStore.repoDrift()`.
- No component depends on another module's model choice except through `MoxhiPreferences` and role-based lookups. There is no global singleton registry tying directories to hardcoded filenames.
- Tests exercise both `MoxhiModelFiles` mappings and store behaviors, reducing regression risk when adding families or revising pinned files.

**Diagram sources**
- [MoxhiModelFiles.kt:161-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L161-L216)
- [MoxhiModelStore.kt:112-155](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L112-L155)
- [MoxhiDownloadService.kt:24-107](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDownloadService.kt#L24-L107)
- [MoxhiTranslationService.kt:487-492](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L487-L492)

**Section sources**
- [MoxhiModelFiles.kt:161-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L161-L216)
- [MoxhiModelStore.kt:112-155](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L112-L155)
- [MoxhiDownloadService.kt:24-120](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDownloadService.kt#L24-L120)

## Performance Considerations
- The heaviest operation is computing SHA-256 over a ~150 MB file. The implementation reads in 64 KB blocks and honors `ensureActive()` to keep coroutines responsive.
- `downloadMissing` measures progress through the sum of declared sizes rather than continuously polling individual staged files, avoiding repeated filesystem enumeration.
- Resume reduces bandwidth on transient connectivity loss, provided the server honors `Range`. A rejected range forces a clean retry from byte 0.
- Tree drift is intentionally restricted to a small amount of JSON. Reads above 512 KB bail out early so a malformed or unexpectedly large response cannot cause unnecessary work.
- The WakeLock is capped at six hours to avoid holding device resources indefinitely; longer downloads will fail gracefully through the foreground service timeout callback.
- Because `isDownloaded` short-circuits on `.meta` and length, switching between fully installed models is essentially instantaneous and avoids redundant hashing.

## Troubleshooting Guide

| Symptom | Likely cause | Corrective action |
|---|---|---|
| `MoxhiChecksumMismatch` | The CDN or intermediate network returned fewer or different bytes than the pinned commit. | Cancel or retry the download. Let `downloadMissing` re-fetch through the standard `resolve/<commit>/` link; do not manually patch model files. |
| App refuses to use an existing model file | The file's length or `.meta` SHA-256 no longer matches the pinned signature. | Re-download the affected family. A length or digest change marks the file missing rather than trusting it. |
| Old `fp32` directory still present | Older installation predating multi-family folders. | Restart the app. `migrateLegacyFolders()` removes it once. Manual removal is safe if the service is not running. |
| Existing single-set `model` directory ignored | `set.folder` is not `MOXHO60`, so the rename path is skipped. | Use the configured model family; or confirm the app is requesting `MOXHI60` for automatic migration. |
| Half-downloaded model appears corrupt | Process died or network failed during staging. | The next launch deletes `.bak`/`.meta.bak` orphans and `.meta.part`, cleans unrecognized staged filenames, and resumes from byte 0 if the server accepts `Range`. |
| Long download disappears without progress | Android 15 expired the `dataSync` foreground task. | WakeLock release is followed by `onTimeout(startId, type)`, which cancels with `clearStaging = false` so resume data remains. Retry from the UI. |
| `HACHIMI60` produces broken translations or invalid output logs | Using the unsupported q8 decoder. | Install the fp16 family from `fp16/`; q8 returns EOS too early and is explicitly avoided. |
| Drift warning appears but download never starts | Policy rejects automatic installation of untested commits. | Review the newer commit locally, re-run `hack/reproducer/moxhi60check`, and pin it only through deliberate code changes. |

**Section sources**
- [MoxhiModelStore.kt:67-86](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L67-L86)
- [MoxhiModelStore.kt:112-198](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L112-L198)
- [MoxhiModelStore.kt:200-251](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L200-L251)
- [MoxhiModelStore.kt:253-334](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L253-L334)
- [MoxhiDownloadService.kt:98-120](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDownloadService.kt#L98-L120)
- [MoxhiModelFiles.kt:36-44](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L36-L44)

## Conclusion
The MoxhiMT model subsystem trades convenience for reproducibility. Every downloadable artifact is identified by its repo, exact commit, pathname, size, and SHA-256. Local `.meta` records make `isDownloaded` fast and resilient against truncation or rotation, while the staged download and backup-backed swap protect the working model from network failures, partial writes, and process death. Remote drift is visible but never acted upon automatically, ensuring that only model variants verified against the author’s sample sentence reach users. Role-based `encoderOf`/`decoderOf` lookups keep future exporter differences out of inference code, and a six-hour `dataSync` WakeLock boundary aligns with Android 15 expectations so background downloads are neither abandoned mid-flight nor held past reasonable limits.

## Appendices

### Appendix A: Verified File Inventory Summary
`MoxhiModelFiles` pins the following responsibilities:

- `MOXHI60`: `config.json`, `tokenizer.json`, quantized encoder, merged quantized decoder.
- `MOXHI30`: `config.json`, `tokenizer.json`, FP32 encoder, merged FP32 decoder.
- `HACHIMI30`: `config.json`, `tokenizer.json`, quantized encoder, merged quantized decoder.
- `HACHIMI60`: `fp16/config.json`, `fp16/trim_meta.json`, `fp16/encoder_model.onnx`, `fp16/decoder_model.onnx`, plus `MOXHI60`'s shared `tokenizer.json`.

Each row includes a lowercase hex `sha256` and decimal `size`. These values are computed from committed artifacts, not generated from a moving branch.

**Section sources**
- [MoxhiModelFiles.kt:118-205](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L118-L205)

### Appendix B: Test Coverage Anchors
- `MoxhiModelFilesTest` asserts that `encoderOf` and `decoderOf` find files containing the expected keywords for every set.
- `MoxhiModelStoreTest` validates lifecycle behavior around staging, `.meta` parsing, version reuse, and integrity guarantees.

**Section sources**
- [MoxhiModelFilesTest.kt:82-83](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFilesTest.kt#L82-L83)
- [MoxhiModelStoreTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStoreTest.kt)

### Appendix C: Verification Harness
`hack/reproducer/moxhi60check/Moxhi60Check.java` loads each candidate tokenizer and ONNX graph into ONNX Runtime and prints:

- Tokenizer type, vocabulary length, merge count, byte-fallback presence, control-token IDs, and first/last merges.
- Encoder and decoder input/output names, tensor types, and shapes.

New candidates must pass this check before their `revision` and `MoxhiModelFile` rows enter release code.

**Section sources**
- [Moxhi60Check.java:1-62](file://hack/reproducer/moxhi60check/Moxhi60Check.java#L1-L62)