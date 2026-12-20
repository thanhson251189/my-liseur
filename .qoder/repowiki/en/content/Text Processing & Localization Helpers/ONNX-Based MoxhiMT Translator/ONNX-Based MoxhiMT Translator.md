# ONNX-Based MoxhiMT Translator

<cite>
**Referenced Files in This Document**
- [MoxhiModelFiles.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt)
- [MoxhiModelStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt)
- [MoxhiDownloadService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDownloadService.kt)
- [MoxhiTokenizer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt)
- [MoxhiBeamSearch.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt)
- [MoxhiContext.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt)
- [MoxhiDialogueText.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueText.kt)
- [MoxhiGlossary.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt)
- [MoxhiPolish.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt)
- [MoxhiSimplifiedContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSimplifiedContainer.kt)
- [MoxhiOnnxTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt)
- [MoxhiPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt)
- [MoxhiSettingsRows.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt)
- [MoxhiTextConverter.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt)
- [MoxhiBenchmark.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt)
- [MoxhiCompare.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiCompare.kt)
- [PageTranslationRefreshTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefreshTest.kt)
- [moxhimt.md](file://docs/fork/moxhimt.md)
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

`mymoxhimt` is the fork-only, local neural translation path for Chinese-to-Vietnamese reading. Instead of calling a cloud provider, it runs a Marian-style encoder–decoder model packaged as two ONNX graphs plus a SentencePiece tokenizer. The user downloads the model set into an application data directory that is excluded from backups; the UI exposes model choice, download progress, context-window usage, glossary terms, simplified-character display, and bilingual output.

The most important property of the design is that no unverified bytes reach the live model directory. A model set is pinned to one repository commit and each file carries its expected SHA-256 and length. New files are downloaded into a staging subdirectory, verified again during the move, backed up before installation, and atomically swapped only when every needed file is intact.

This document explains the full pipeline: model selection and download, tokenizer preprocessing, beam decoding, context windowing, dialogue punctuation handling, glossary overrides, punctuation polish, simplified container serialization, the `MoxhiOnnxTranslator` inference facade, configuration persistence, page-refresh coordination, text conversion, and the development benchmark and comparison tools. It also notes platform requirements, memory behavior, and the trade-off between beam width and latency, then cross-references how this translator participates in the same service contract used by cloud translators.

## Project Structure

All new code lives under one fork package inside the Android application module. The public-facing runtime is `MoxhiOnnxTranslator`, but the surrounding subsystems control storage, network, UI state, input normalization, tokenization, decoding, context windowing, output polish, and on-device document conversion.

```mermaid
graph TB
    Settings["MoxhiSettingsRows<br/>Model picker, download controls, switches"]
    Preferences["MoxhiPreferences<br/>SharedPreferences + StateFlow"]
    Store["MoxhiModelStore<br/>Staging, backup, checksum swap"]
    Files["MoxhiModelFiles<br/>Pinned files, roles, SHAs"]
    Download["MoxhiDownloadService<br/>Foreground + wake lock"]
    Service["MoxhiTranslationService<br/>(fork hook)<br/>Batch translate, sessions"]
    Translator["MoxhiOnnxTranslator<br/>ONNX encode / decode"]
    Tokenizer["MoxhiTokenizer<br/>NFKC, BPE, byte fallback"]
    Beam["MoxhiBeamSearch<br/>log-softmax, top-k, expand"]
    Context["MoxhiContext<br/>Sentences, tail extraction"]
    Polish["MoxhiPolish<br/>Quotes and terminator repair"]
    Glossary["MoxhiGlossary<br/>Term replacement"]
    Dialogue["MoxhiDialogueText<br/>Quoted italics"]
    Container["MoxhiScriptConversion<br/>and MoxhiSimplifiedContainer"]
    Converter["MoxhiTextConverter<br/>Traditional to simplified"]

    Settings --> Preferences
    Settings --> Store
    Store --> Files
    Download --> Store
    Service --> Translator
    Translator --> Tokenizer
    Translator --> Beam
    Translator --> Context
    Translator --> Polish
    Service --> Glossary
    Settings --> Dialogue
    Container --> Converter
    Container --> Preferences
```

**Diagram sources**
- [MoxhiModelFiles.kt:10-105](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L10-L105)
- [MoxhiModelStore.kt:22-95](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L22-L95)
- [MoxhiDownloadService.kt:37-133](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDownloadService.kt#L37-L133)
- [MoxhiOnnxTranslator.kt:26-93](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L26-L93)
- [MoxhiTokenizer.kt:11-79](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L11-L79)
- [MoxhiBeamSearch.kt:6-81](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt#L6-L81)
- [MoxhiContext.kt:6-86](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L6-L86)
- [MoxhiPolish.kt:21-106](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L21-L106)
- [MoxhiGlossary.kt:10-112](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L10-L112)
- [MoxhiSimplifiedContainer.kt:24-144](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSimplifiedContainer.kt#L24-L144)
- [MoxhiTextConverter.kt:6-124](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt#L6-L124)

**Section sources**
- [MoxhiModelFiles.kt:1-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L1-L216)
- [moxhimt.md:1-681](file://docs/fork/moxhimt.md#L1-L681)

## Core Components

| Responsibility | Primary type | Main inputs | Main outputs | Failure behavior |
|---|---|---|---|---|
| Pinned model layout | `MoxhiModelSet`, `MoxhiModelFile`, `MoxhiModelFiles` | Model set enum | File list with repo, commit, role, size, SHA-256 | Unknown revision or broken file table cannot be reached through normal API because callers look up by role |
| Download and install | `MoxhiModelStore` | Existing store root, set definition | Verified files in live folder | `MoxhiChecksumMismatch` when pin does not match; interrupted run keeps old model |
| Background download | `MoxhiDownloadService` | Notification channel, download state stream | Foreground service lifecycle and wake lock | Timeout cancels download without clearing staging unless requested explicitly |
| Text segmentation | `MoxhiTokenizer` | UTF-8 string, tokenizer JSON | Integer ID sequence | Throws on malformed merge entry, missing EOS token, or unknown token without byte fallback |
| Decoding loop | `MoxhiBeamSearch` | Logits per beam, active beams, width, EOS id | Next live beams and finished hypotheses | Guarded by explicit beam width cap; greedy mode stops at first EOS |
| Context slicing | `MoxhiContext` | Preceding passage, reply | Matched last segment or `null` | Rejects joint answers whose part count differs from source parts |
| Dialogue formatting | `MoxhiDialogueText` | Source sentence | Quoted ranges and annotated string | Unmatched opener is ignored rather than forcing a closer |
| Glossary override | `MoxhiGlossary` | Source sentence, answer, term list | Answer with matching shapes replaced | No-op when no usable rule matches; rejects short rendering collisions |
| Punctuation polish | `MoxhiPolish` | Original source, raw answer | Polished answer | Never invents words; drops trailing empty quote, copies terminator only when present in source |
| Simplified container | `MoxhiScriptConversion`, `MoxhiSimplifiedContainer` | Book container, manifest, converter | Converted HTML resources or passthrough container | Keeps original charset and byte-length alignment |
| Inference facade | `MoxhiOnnxTranslator` | Sentence, optional context, cancellation probe | Vietnamese sentence or refused retry | Honors cancellation, closes ONNX tensors, never starts two translations concurrently |
| Preferences | `MoxhiPreferences` | Application `SharedPreferences` | `StateFlow` values visible to all instances | Badly persisted value degrades to default without crashing UI |
| Translation settings UI | `MoxhiSettingsRows` | `MoxhiTranslationService` | Download controls, update check, speed test, delete dialog | Cancelled background work is reported without corrupting already-downloaded model |
| Text conversion | `MoxhiTextConverter`, `MoxhiScriptDetect` | Traditional map or declared language tags | Same-length HTML or converted string | Skips comments, CDATA sections, script/style bodies, and malformed lines |
| Benchmark tool | `MoxhiBenchmark` | Downloaded model sets | Median time alone, median time with context, disk MB, misplit count | Measurement excludes process-wide native heap readings |
| Compare tool | `MoxhiCompare` | Passage and available sets | Per-set outcome rendered in a scrollable dialog | Empty outcomes are preserved until cancellation or failure |

**Section sources**
- [MoxhiModelFiles.kt:10-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L10-L216)
- [MoxhiModelStore.kt:22-230](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L22-L230)
- [MoxhiDownloadService.kt:37-226](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDownloadService.kt#L37-L226)
- [MoxhiTokenizer.kt:11-165](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L11-L165)
- [MoxhiBeamSearch.kt:6-81](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt#L6-L81)
- [MoxhiContext.kt:6-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L6-L90)
- [MoxhiDialogueText.kt:12-72](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueText.kt#L12-L72)
- [MoxhiGlossary.kt:10-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L10-L117)
- [MoxhiPolish.kt:21-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L21-L111)
- [MoxhiSimplifiedContainer.kt:24-155](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSimplifiedContainer.kt#L24-L155)
- [MoxhiTextConverter.kt:6-138](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt#L6-L138)
- [MoxhiOnnxTranslator.kt:26-363](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L26-L363)
- [MoxhiPreferences.kt:14-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L14-L151)
- [MoxhiSettingsRows.kt:40-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt#L40-L200)
- [MoxhiBenchmark.kt:17-251](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt#L17-L251)
- [MoxhiCompare.kt:27-248](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiCompare.kt#L27-L248)

## Architecture Overview

The translator has three cooperating layers. The **storage layer** defines what a model set is and guarantees integrity. The **inference layer** converts text to IDs, runs encoder once, then performs iterative single-prefix beam search over the decoder graph. The **presentation and integration layer** handles bilingual display, dialogue italics, glossary replacement, punctuation repair, and retranslation triggers.

```mermaid
flowchart TD
    Start(["Book page or selected paragraph"]) --> Convert{"Should display simplified?"}
    Convert -->|Yes| Wrap["MoxhiSimplifiedContainer<br/>per-resource conversion"]
    Convert -->|No| ReadPage["Read page HTML"]
    Wrap --> ReadPage
    ReadPage --> Segment["Split into sentences"]
    Segment --> Encode["MoxhiTokenizer.encode<br/>NFKC, whitespace split, BPE"]
    Encode --> RunEncoder["Encoder run once"]
    RunEncoder --> BeamLoop["Iterative decoder beam search"]
    BeamLoop --> RawAnswer["Raw Vietnamese token ids"]
    RawAnswer --> Decode["MoxhiTokenizer.decode"]
    Decode --> TailCheck{"Reply splits into<br/>expected parts?"}
    TailCheck -->|No| Retranslate["Translate selected sentence alone"]
    TailCheck -->|Yes| Polish["MoxhiPolish.repair"]
    Retranslate --> Polish
    Polish --> Glossary["MoxhiGlossary.apply"]
    Glossary --> Format["MoxhiDialogueText.quotedRanges"]
    Format --> Cache["MoxhiTranslationService cache identity"]
    Cache --> Refresh{"Any changed preference?"}
    Refresh -->|No| Show["Display bilingual result"]
    Refresh -->|Yes| PageRefresh["PageTranslationRefresh<br/>triggers reader retranslate"]
    PageRefresh --> Show
```

**Diagram sources**
- [MoxhiTextConverter.kt:6-124](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt#L6-L124)
- [MoxhiSimplifiedContainer.kt:24-144](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSimplifiedContainer.kt#L24-L144)
- [MoxhiTokenizer.kt:37-79](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L37-L79)
- [MoxhiOnnxTranslator.kt:96-125](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L96-L125)
- [MoxhiBeamSearch.kt:53-73](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt#L53-L73)
- [MoxhiContext.kt:47-65](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L47-L65)
- [MoxhiPolish.kt:37-55](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L37-L55)
- [MoxhiGlossary.kt:39-88](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L39-L88)

The architecture deliberately isolates responsibilities so that failures stay close to their origin. A checksum mismatch never reaches the running model; a tokenizer without EOS throws eagerly; a cancelled request propagates immediately; a joint answer that does not split back cleanly becomes a shorter, safer fallback instead of half of another sentence.

## Detailed Component Analysis

### Model Selection and Download Pipeline

`MoxhiModelSet` names four downloadable families. Each provides a folder name, Hugging Face repository, commit revision, beam width, and generation tag. Generation number changes whenever the model’s decoding or subsequent answer repair can produce a different sentence for the same input.

`MoxhiModelFiles` supplies files by role rather than hard-coded filename. The encoder, decoder, configuration, tokenizer, and conditional trimmed-vocabulary table are located by filename content such as `encoder`, `decoder`, `config.json`, `tokenizer.json`, or `trim_meta.json`. This matters because HACHIMI60 uses a split export without merged decoder inputs, while the other three provide merged decoder graphs.

`MoxhiModelStore` owns the directory tree under `noBackupFilesDir/mymoxhimt/<model-folder>/`. It performs three legacy migrations on startup: deleting the obsolete `fp32` folder, renaming the single-model `model` folder into `model-60`, and discarding orphaned `.bak` and `.meta.part` entries left by a previous crash. Its atomic install algorithm is:

1. Collect files still missing from the pinned digest.
2. Download each missing file into `staging/`, computing SHA-256.
3. Verify digest and declared size for every candidate.
4. If any file fails verification twice, throw `MoxhiChecksumMismatch` without touching existing model files.
5. For every file being installed, back up the live copy and its `.meta` to `.bak`/`.meta.bak`.
6. Write new metadata through a `.meta.part` temporary file.
7. Remove stale backups only after all replacements succeed.

The foreground downloader promotes a low-importance notification, updates progress no faster than five times per second, acquires a partial wake lock with the `dataSync` six-hour timeout, and releases it when the download completes, is explicitly cancelled, or hits the foreground-service timeout. Cancelling with staging cleared removes incomplete files; preserving staging lets the same run resume later.

```mermaid
sequenceDiagram
    participant User as "Reader"
    participant Settings as "MoxhiSettingsRows"
    participant Store as "MoxhiModelStore"
    participant Service as "MoxhiDownloadService"
    participant Repo as "Hugging Face"
    participant Disk as "Phone Storage"

    User->>Settings: Select model and start download
    Settings->>Store: downloadMissing(progress)
    Store->>Disk: Create staging/
    Store->>Repo: GET resolve URL for missing file
    Repo-->>Store: Redirected CDN response
    Store->>Disk: Write file + compute sha256
    Store->>Store: Validate size and pinned digest
    alt All files verified
        Store->>Disk: Back up live files .bak/.meta.bak
        Store->>Disk: Move staging/ to live location
        Store->>Disk: Write final .meta
        Store->>User: Show “downloaded”
    else Digest mismatch
        Store->>Store: Discard staged file
        Store-->>User: MoxhiChecksumMismatch
    end
```

**Diagram sources**
- [MoxhiModelStore.kt:95-230](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L95-L230)
- [MoxhiModelFiles.kt:117-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L117-L216)
- [MoxhiDownloadService.kt:65-158](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDownloadService.kt#L65-L158)

Repository drift detection does not fetch newer models. It calls `/api/models/<repo>/tree/main?recursive=true` and compares published LFS OIDs against the pinned hashes. When nothing matched the commit table yet the current branch has moved, the settings screen reports that a newer model exists, but the actual update must go through a code change that reruns the author sample.

### Tokenizer Preprocessing

`MoxhiTokenizer` is a pure-JVM implementation of the model’s exported `tokenizer.json`. It stores vocabulary tokens and merges indexed by rank, so BPE merging repeatedly selects the lowest-rank neighboring pair.

Encoding proceeds as follows:

1. Normalize text with NFKC.
2. Split on runs of whitespace.
3. Prepend `▁` to every word.
4. Expand each character to a vocabulary token or byte-fallback form.
5. Repeatedly merge adjacent symbol pairs by ascending rank.
6. Append EOS token when encoding a complete sentence.

Decoding stops at EOS, drops padding and start tokens, converts unknown tokens into replacement glyphs, reassembles byte-fallback groups into UTF-8, and strips exactly one leading space created by the first `▁`.

The tokenizer can tolerate unknown characters through byte fallback. Turning it off collapses them into `<unk>` instead, which is intentionally stricter for debugging vocabulary coverage.

**Section sources**
- [MoxhiTokenizer.kt:11-165](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L11-L165)

### Context Window Management

The model was trained on individual Chinese-to-Vietnamese sentence pairs and sees at most 512 positions. Context is therefore small, carefully positioned, and retried locally when it breaks the sentence boundary.

`jointSource` takes the last sentences of the supplied context from newest to oldest, skipping any that would exceed the remaining budget. It reserves eight positions for the joined output so the encoder attention does not shift away from the real prompt when the combined length exactly equals the position limit. Sentences are appended in their encoded form without trailing EOS, and the target passage’s own terminated IDs are always included last.

When the decoder returns more than one Vietnamese sentence, `tail` expects the exact same number of segments as were sent. It accepts the last segment only if:

- The reply contains non-whitespace text.
- It ends with a valid terminator after closing quotes and brackets have been removed.
- The segment count equals the number of source segments sent.

A mismatch means the model merged sentences or stopped mid-punctuation, so the caller falls back to translating just the requested sentence. That fallback may cost a second model run, but it avoids showing corrupted context.

The context switch mutates the cached model identity. Changing it requires the reader to retarget and rerun page translation so no page mixes responses with and without prior context.

```mermaid
flowchart TD
    Start(["Translate(text, context)"]) --> CheckContext{"context is blank?"}
    CheckContext -->|Yes| Alone["Encode and decode sentence alone"]
    CheckContext -->|No| Budget["Budget = maxPositionEmbeddings − passage − 8"]
    Budget --> AddSentences["Add latest context sentences while they fit"]
    AddSentences --> Enough{"At least one whole sentence added?"}
    Enough -->|No| Alone
    Enough -->|Yes| Joint["Joint encode + beam decode"]
    Joint --> Split{"reply.parts == sent.parts?"}
    Split -->|Yes| ValidTail{"Tail has letters/digits<br/>and ends with terminator?"}
    ValidTail -->|Yes| ReturnTail["Return matched last segment"]
    ValidTail -->|No| Alone
    Split -->|No| Alone
```

**Diagram sources**
- [MoxhiOnnxTranslator.kt:127-162](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L127-L162)
- [MoxhiContext.kt:30-65](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L30-L65)

**Section sources**
- [MoxhiContext.kt:6-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L6-L90)
- [MoxhiOnnxTranslator.kt:127-162](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L127-L162)

### Beam Decoding Loop

Marian-style decoding is implemented separately from tensor handling:

| Stage | Purpose | Complexity characteristics |
|---|---|---|
| Log-softmax | Numerically subtracts the maximum before exponentiating | Linear in output dimension |
| Top-K | Maintains the best `count` indices by scanning the array once | `O(output × count)` without sorting |
| Expand | Extends every live beam by the strongest tokens | Scales with `(live beams) × (beamWidth)` |
| Normalized score | Divides cumulative log probability by `tokens.size + 1^ALPHA` | Constant-time per hypothesis per step |

The default beam width is four. Greedy execution uses width one and terminates as soon as the first hypothesis emits EOS. Wider search improves lexical coverage but multiplies per-step decoder runs and increases memory because each live beam keeps its prefix.

For the split HACHIMI60 export, decoder logits contain only the trimmed output vocabulary. Every next-step token fed to the decoder is resolved through `keepIds`, but only the column index is stored in generated sequences. The decoder's learned embedding side is unaffected because it receives real token IDs.

Memory management is explicit: source tensors, attention masks, past-value caches, and decoder step buffers are closed in `finally` blocks, and session closing is itself synchronized with translation so an open ONNX inference cannot observe a destroyed session.

**Section sources**
- [MoxhiBeamSearch.kt:6-81](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt#L6-L81)
- [MoxhiOnnxTranslator.kt:165-287](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L165-L287)

### Dialogue-Aware Post-Processing

Two components shape dialogue. `MoxhiDialogueText` finds quoted regions using a forward-close table covering straight quotes, ideographic brackets, double-angle marks, and Japanese corner brackets. An unmatched opening quote remains plain. Its annotated variant wraps every quoted span in true italic style rather than relying on theme italics, using a bundled Inter-Italic face that covers Vietnamese glyphs.

`MoxhiPolish` repairs punctuation mechanically. Straight ASCII quotes become alternating typographic quotation marks. An empty quote at the end of a sentence is dropped only when there is still readable text before it, since a dangling opening quote promises unwritten speech. If the sentence lacks an ending mark, the policy copies only the terminating shape found in the corresponding Chinese source — period, exclamation, question mark, or ellipsis — and translates those three markers into the book’s half-width Latin equivalents. A source without a terminator leaves the Vietnamese sentence untouched.

The guarantee is word preservation: nothing here inserts vocabulary. Lengthening a cut sentence is out of scope for polishing; that belongs to longer prompts or a stronger model.

**Section sources**
- [MoxhiDialogueText.kt:12-72](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueText.kt#L12-L72)
- [MoxhiPolish.kt:21-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L21-L111)

### Glossary Overrides

A glossary term records three values: the source string the reader typed, the model’s observed bare-term answer captured when the term was added, and the preferred written form. Replacement rules are generated for both the model’s discovered rendering and the original source token, unless either form equals the desired spelling.

Rules are sorted longest-first so a two-syllable proper name is not partially rewritten by a shorter matching word. The scan walks left to right and never revisits consumed characters, preventing one glossary rule from mutating text already produced by another. Boundary checks prevent rewriting across letter or digit edges, and very short candidate strings are rejected as ordinary syllables.

Serialization is a JSON array of term objects. On deserialization, missing or blank fields are silently skipped. This makes the settings screen resilient to manually edited preferences.

**Section sources**
- [MoxhiGlossary.kt:10-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L10-L117)

### Simplified Container Serialization

Simplified display is implemented as a document wrapper rather than a preconversion. `MoxhiScriptConversion` decides at open time whether a book should use simplified characters based on declared languages and an early-page character sample. If conversion applies, it installs `MoxhiSimplifiedContainer`, which intercepts only HTML and XHTML resources.

Conversion preserves structural safety by:

- Converting one traditional character to one simplified character.
- Copying comment blocks and CDATA verbatim.
- Skipping entire script and style elements.
- Parsing attributes safely so an embedded `>` does not truncate a tag.
- Detecting declaration, XML `encoding`, meta `charset`, and common BOMs.
- Returning the same original charset on the way out.

Because one character maps directly to one character, the reader’s cursor positions and selection rects remain aligned with the unchanged original resource.

**Section sources**
- [MoxhiTextConverter.kt:6-138](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt#L6-L138)
- [MoxhiSimplifiedContainer.kt:24-155](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSimplifiedContainer.kt#L24-L155)

### Core Inference Facade

`MoxhiOnnxTranslator` is the public entry point for ONNX inference. It opens an `OrtEnvironment`, two `OrtSession` instances with optimization level `ALL_OPT`, and a tokenizer. Both sessions share options, which are owned by the translator and released in `close()`.

Public method summary:

| Member | Parameters | Returns | Behavior |
|---|---|---|---|
| `translate` | `text`, optional `context`, optional `isCancelled` probe | `String` | Bounded, serialized call returning the polished Vietnamese sentence or the sentence asked for after joint refusal |
| `open` | Encoder file, decoder file, tokenizer, config, `maxNewTokens`, optional `keepIds`, optional `beamWidth`, `setLabel` | `MoxhiOnnxTranslator` | Creates environment, loads graphs, or cleans up partial sessions |
| `close` | none | `Unit` | Closes encoder, decoder, and shared session options under the translation lock |
| `boundToPositions` | ID list, position ceiling, EOS ID | ID list | Truncates above the ceiling while preserving EOS at the boundary |
| `keepIdsFrom` | JSON string | `IntArray` | Reads trimmed-output column mapping |
| `pastInputNames` | Number of decoder layers | List of input names | Names `past_key_values.<layer>.<side>.<key|value>` in graph order |

Key behavioral contracts:

- `translate` is synchronized on a private lock.
- A cancelled request throws `CancellationException` immediately.
- A joint source whose reply does not split into the expected number of segments causes a second, isolated translation.
- The default context window is disabled by `MoxhiPreferences.contextWindow`.
- Maximum new tokens defaults to 128.
- Debug logging emits timestamped per-sentence metrics under tag `moxhi-run`.
- `close()` holds the lock so no in-flight native ONNX inference observes a destroyed encoder or decoder.

The tokenizer encodes up to `maxPositionEmbeddings`, truncating toward the end while appending EOS. The encoder is executed once per translation; the decoder runs iteratively for up to `maxNewTokens` steps or until all beams finish.

**Section sources**
- [MoxhiOnnxTranslator.kt:26-363](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L26-L363)

### Configuration and Persistence

`MoxhiPreferences` stores fork-only settings in a private `SharedPreferences` instance named `mymoxhimt`. Each setting is a singleton `MutableStateFlow` shared across all readers of the same `Application` context, so settings pages, translation sheets, and readers observe one change without event plumbing.

| Key | Default | Purpose | UI and effect |
|---|---|---|---|
| `bilingual` | `true` | Show source above translated text | Settings row; cached model identity stays independent |
| `simplify_reading` | `true` | Open traditional books simplified | Script detection and simplified container wrap decision |
| `italic_dialogue` | `false` | Render quoted passages in italics | Settings row and compare result presentation |
| `model_set` | `MOXHI60` | Which downloadable family translates | Settings dropdown; forces retranslate on switch |
| `context_window` | `false` | Include preceding sentences with the prompt | Adds `-ctx1` suffix to cached model identity |
| `terms` | `[]` | Stored MoxhiTerm list | Glossary editor; drives `termsRevision` |
| `terms_revision` | `0` | Monotonic counter | Forces cache invalidation when terms change |

Every term mutation writes both `terms` and increments `terms_revision`. Because the cached service identity mixes these values, adding or removing a term causes previously saved results to be regenerated rather than displayed alongside newer ones.

The settings UI shows brand labels, approximate pinned sizes, already-installed sizes, update availability, benchmark results, and per-model deletion confirmation. Switching models is confirmed explicitly, since switching recomputes translations.

**Section sources**
- [MoxhiPreferences.kt:14-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L14-L151)
- [MoxhiSettingsRows.kt:40-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt#L40-L200)

### Reader Hook and Page Refresh Coordination

The page-refresh mechanism depends on `PageTranslationModes`, `TranslationSettingsTracker`, and the snapshot comparison logic tested in `PageTranslationRefreshTest`. Rather than assuming a file called `PageTranslationRefresh.kt` exists in the checked-out source, the test documents the contract precisely:

| Scenario | Expected behavior |
|---|---|
| Nested `enterSettings` and `exitSettings` calls | Counter stays positive while nested screens exist |
| Extra `exitSettings` calls below zero | Clamped to `false`; next enter behaves normally |
| Cache clear notifications | Each notification increments `cacheClearRevision` |
| Live page translation mode restored | Falls back to restoring mode, then saved mode |
| Any Moxhi setting changes while the page is active | Defers retranslation while the settings screen is open |
| Settings screen closes after a change | Performs retranslation exactly once |
| Provider, server name, Gemini model, target language, context size, or book context changes | Treated like any other relevant change |
| `pageActive = false` | No retranslation |
| Explicit changes currently in flight | Delay until in-flight change count drops |
| Lifecycle not started | No retranslation |
| Changed bilingual toggle reverted to applied value | Ignored |

Retranslation uses `activePageTranslationMode` and `resolveRetranslateMode`, so a change to the translation target can switch from app locale following back to an explicit target chosen by the user.

The practical meaning is that changing `simplifyReading`, `italicDialogue`, `modelChoice`, `contextWindow`, or `termsRevision` does not rebuild the translator mid-read. Instead, it bumps a dependency the reader observes, waits for the settings flow to close, and then resynchronizes the displayed translation.

**Section sources**
- [PageTranslationRefreshTest.kt:17-184](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefreshTest.kt#L17-L184)

### Development Tools

`MoxhiBenchmark` runs a fixed Chinese sentence list through every downloaded model set and computes:

- Median time per sentence alone.
- Median time with the previous sentence passed as context.
- Installed disk size in megabytes.
- Number of joint replies equal to the standalone reply, indicating the context window was refused.

The fixed sentence list contains ten ordinary samples, three progressively difficult cases, a deliberately subject-dropped case intended to exercise context windowing, and a Latin-word sentence that validates transparent pass-through. Warm-up execution is performed on the first sample so the measurement reflects sentence throughput rather than graph load time. Results are kept under an explicit state sealed interface so rotation survives the operation.

The comparison dialog sends one passage through all fully downloaded sets, renders waiting/busy/done/failed outcomes per model, allows copying output, and offers to make the chosen model active. Outcomes are cached per passage and per service instance, and cancellation removes a pending outcome rather than leaving stale busy state.

**Section sources**
- [MoxhiBenchmark.kt:17-251](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt#L17-L251)
- [MoxhiCompare.kt:27-248](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiCompare.kt#L27-L248)

### Concrete Usage Examples

#### Add a model

1. Open the MoxhiMT section in Translation settings.
2. Choose a model set from the dropdown.
3. Confirm the prompt explaining that switching triggers retranslation.
4. Tap the download control.
5. Observe the percentage notification; tap cancel if you want to discard staged bytes.
6. Wait for `downloaded` status. A new commit will appear only as a settings hint, never as an automatic install.

The installer keeps the previously working model until every staged file passes SHA-256 verification and size checking.

**Section sources**
- [MoxhiSettingsRows.kt:113-192](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt#L113-L192)
- [MoxhiModelStore.kt:165-230](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L165-L230)

#### Configure a tokenizer

The tokenizer is loaded from each model set’s pinned `tokenizer.json`. To adapt vocabulary behavior:

1. Ensure the chosen model’s `tokenizer.json` contains a valid `</s>` entry and a defined `unk_token`.
2. Leave `byte_fallback` enabled to keep rare characters as byte sequences instead of generic unknown tokens.
3. Verify the model set still passes the author’s sample sentence after any tokenizer change.
4. Update the model set’s `gen` number if decoding output semantics change.
5. Keep the commit pinned to `MoxhiModelSet.revision` so future repository edits do not alter installed bytes.

**Section sources**
- [MoxhiTokenizer.kt:117-165](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L117-L165)
- [MoxhiModelFiles.kt:120-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L120-L216)

#### Translate a paragraph

Paragraphs are split into sentences, translated independently, recombined, polished, glossary-applied, and optionally italicized where quoting appears. If enabling context windowing produces fewer or more segments than requested, the affected sentence is retried without context.

**Section sources**
- [MoxhiOnnxTranslator.kt:96-162](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L96-L162)
- [MoxhiContext.kt:47-65](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L47-L65)
- [MoxhiPolish.kt:37-106](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L37-L106)
- [MoxhiGlossary.kt:39-88](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L39-L88)

#### Enable glossary terms

1. Translate the sentence containing the term so the app captures the model’s current bare-term response.
2. Record the desired form.
3. Save the term.
4. The glossary scans the original source and replaces only matched segments bounded by non-word characters.
5. Changing terms increments `termsRevision`; cached results regenerate.

**Section sources**
- [MoxhiGlossary.kt:10-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L10-L117)
- [MoxhiPreferences.kt:96-113](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L96-L113)

#### Trigger a page refresh after translation completes

Enabling `simplifyReading`, changing `italicDialogue`, selecting another model, turning context windowing on, or modifying glossary terms should trigger a page retranslate. The tracker defers while the settings screen remains open and applies exactly one retranslation when it closes.

**Section sources**
- [PageTranslationRefreshTest.kt:110-183](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefreshTest.kt#L110-L183)
- [MoxhiSettingsRows.kt:152-192](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt#L152-L192)

## Dependency Analysis

```mermaid
classDiagram
    class MoxhiOnnxTranslator {
        -env OrtEnvironment
        -options SessionOptions
        -encoder OrtSession
        -decoder OrtSession
        -tokenizer MoxhiTokenizer
        -config MoxhiConfig
        -maxNewTokens Int
        -beamWidth Int
        -keepIds IntArray
        +translate(text, context, isCancelled) String
        +close() void
    }
    class MoxhiTokenizer {
        -vocab Map
        -ranks Map
        -idToToken Map
        -eosId Int
        -unkId Int
        +encode(text, addEos) List
        +decode(ids) String
        +fromTokenizerJson(json) MoxhiTokenizer
    }
    class MoxhiBeamSearch {
        +logSoftmax(logits) FloatArray
        +topK(values, count) List
        +expand(live, logitsPerBeam, beamWidth, eosId) Pair
        +best(hypotheses) MoxhiBeam
    }
    class MoxhiContext {
        +sentences(text) List
        +tail(reply, parts) String
    }
    class MoxhiGlossary {
        +apply(source, answer, terms) String
        +encode(terms) String
        +decode(json) List
    }
    class MoxhiPolish {
        +repair(source, answer) String
    }
    class MoxhiModelFiles {
        +filesFor(set) List
        +encoderOf(set) MoxhiModelFile
        +decoderOf(set) MoxhiModelFile
        +configOf(set) MoxhiModelFile
        +tokenizerOf(set) MoxhiModelFile
        +trimMetaOf(set) MoxhiModelFile
    }
    class MoxhiModelStore {
        +downloadMissing(onProgress) suspend Unit
        +needsDownload(file) Boolean
        +isDownloaded(file) Boolean
        +repoDrift() suspend Boolean
    }

    MoxhiOnnxTranslator --> MoxhiTokenizer : "encodes and decodes"
    MoxhiOnnxTranslator --> MoxhiBeamSearch : "expands hypotheses"
    MoxhiOnnxTranslator --> MoxhiContext : "builds and splits joint source"
    MoxhiOnnxTranslator --> MoxhiPolish : "repairs punctuation"
    MoxhiModelStore --> MoxhiModelFiles : "reads pinned file list"
    MoxhiOnnxTranslator ..> MoxhiModelFiles : "selected via service/store"
    MoxhiGlossary --> MoxhiOnnxTranslator : "applied around returned answer"
```

**Diagram sources**
- [MoxhiOnnxTranslator.kt:26-363](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L26-L363)
- [MoxhiTokenizer.kt:11-165](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L11-L165)
- [MoxhiBeamSearch.kt:6-81](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt#L6-L81)
- [MoxhiContext.kt:6-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L6-L90)
- [MoxhiGlossary.kt:10-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L10-L117)
- [MoxhiPolish.kt:21-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L21-L111)
- [MoxhiModelFiles.kt:117-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L117-L216)
- [MoxhiModelStore.kt:22-230](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L22-L230)

The main dependency direction is downward: configuration, model files, and store support the translator; translator and post-processing support the presentation layers. There is no circular call path between inference and persistence.

## Performance Considerations

### Platform Requirements

The runner depends on ONNX Runtime loaded from the native APK ABI bundle. Required conditions are:

- ONNX Runtime Java and native libraries for the device CPU ABI.
- Native ARM or x86 translation units exposed to the app.
- An ONNX graph compatible with the runtime’s supported operators.
- Enough heap to hold float inputs, encoder hidden states, and live beam prefixes.
- Permissions granted for foreground data-sync and notifications when downloading large assets.

The library does not implement its own SIMD path; acceleration comes from the ONNX Runtime optimization options enabled during session creation.

### Memory Footprint

Each model family occupies a predictable amount of disk:

| Model family | Approximate pinned size | Graph characteristics |
|---|---|---|
| MoxhiMT-60 int8 | ~87 MB | Encoder and merged quantized decoder |
| MoxhiMT-30 FP32 | ~234 MB | Encoder and merged FP32 decoder |
| HachimiMT-30 int8 | ~57 MB | Smallest set |
| HachimiMT-60 fp16 | ~150 MB | Split decoder and trimmed output vocabulary |

Live memory grows roughly with:

- Encoded prompt length.
- Number of decoder layers.
- Decoder head count and head dimension.
- Beam width.
- Active hypothesis prefix lengths.
- Whether merged decoder past-tensor placeholders are allocated.

The benchmark deliberately does not measure native high-water memory because a process-wide read conflates earlier-loaded models with the measured one. Instead, it reports disk footprint as an exact proxy and relies on separate measurements for per-sentence timing.

### Beam Width versus Latency

A larger beam increases candidate evaluation per token by approximately the beam width, and each extended candidate needs its own next-position logits. The benefits are:

- Better global token ordering.
- Reduced repetition in longer sentences.
- Improved handling of clause chains.

The costs are:

- Roughly proportional increase in decoder runs.
- Longer total latency per sentence.
- Larger active prefix memory for all live beams.
- More chance of a long repeat tail if the model rewards self-consistency over novelty.

Greedy decoding skips beam bookkeeping and stops at the first EOS. It is fastest but produces poorer long-range choices. Four beams is the author-prescribed default and balances quality against latency for these 60M-class exports.

### Position Ceiling Trade-offs

The encoder truncates at `maxPositionEmbeddings`. Adding context reduces available room for the real sentence. Eight reserve positions protect attention from sliding onto the output side when boundaries line up exactly. Sentences exceeding 511 effective positions are truncated, losing information farthest from the terminator.

**Section sources**
- [MoxhiOnnxTranslator.kt:287-363](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L287-L363)
- [MoxhiModelFiles.kt:120-173](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L120-L173)
- [MoxhiBenchmark.kt:57-157](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt#L57-L157)
- [MoxhiBeamSearch.kt:17-52](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt#L17-L52)

## Troubleshooting Guide

| Symptom | Likely cause | Resolution |
|---|---|---|
| Download fails with checksum error | Corrupted CDN file, mirrored cache, or outdated pinned digest | Retry once; verify the repository commit has not changed; otherwise the download is discarded and the old model remains installed |
| Model appears missing after restart | Truncated write, deleted `.meta`, or legacy folder mismatch | `migrateLegacyFolders` restores `model` → `model-60`; missing files are refetched lazily |
| Translation is very slow | Context window is enabled, multiple recent sentences fit in the budget, or a joint reply did not split | Disable context window, inspect `moxhi-run` logs for `ctx` and `joint`, or reduce model size |
| Output repeats itself | Beam search is widening candidates that reinforce each other | Reduce beam width or switch to greedy testing; review output with `MoxhiCompare` |
| Pronoun or subject is wrong | Mandarin often omits subjects, and joint context did not align cleanly | Keep context off by default; test the explicit subject-dropped sentence |
| Reply cuts mid-quote | Model merged sentences or stopped before EOS | `tail` rejects malformed tails and retrains the prompt alone |
| Dialogue italics do not appear | Theme italic font lacks slant or Vietnamese glyphs | Use the bundled Inter-Italic family provided by `moxhiDialogueItalicFamily` |
| Character name changes across chapters | Small model translates the same name inconsistently | Add a glossary term from the model’s recorded bare response |
| Punctuation looks foreign | Model inserted straight ASCII quotes or omitted terminal marks | Rely on `MoxhiPolish`; it does not change words |
| Old result shown after glossary change | Cached identity still matches old term set | Changes to terms automatically bump `termsRevision` and force retranslation |
| Settings change does not refresh the page | Settings screen is still open or an explicit change is in flight | Close the settings screen and wait for the deferred retranslator to fire |
| ONNX session leaks | Session opened outside the try block | Use `MoxhiOnnxTranslator.open`, which closes partial encoder and decoder before rethrowing |

Diagnostic tags used by the runtime include:

- `moxhi-run` – set label, elapsed milliseconds, source token count, context flag, joint flag, and resident-set size when built in debug mode.
- `moxhi-bench` – per-sentence alone and joint answers, median numbers, disk size, and misplit counts.
- `moxhi-script` – declared languages, counted traditional characters, and final conversion decision.

**Section sources**
- [MoxhiOnnxTranslator.kt:127-140](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L127-L140)
- [MoxhiModelStore.kt:44-59](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L44-L59)
- [MoxhiGlossary.kt:39-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L39-L117)
- [MoxhiDialogueText.kt:40-72](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueText.kt#L40-L72)
- [MoxhiPolish.kt:37-106](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L37-L106)
- [MoxhiTextConverter.kt:110-138](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt#L110-L138)
- [PageTranslationRefreshTest.kt:99-183](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/PageTranslationRefreshTest.kt#L99-L183)

## Conclusion

`moxhimt` provides a complete local Chinese-to-Vietnamese translation stack built around a pinned ONNX Marian export. Its integrity story is strong: every downloaded byte carries a declared size and SHA-256, staged files are validated twice, live files are backed up before replacement, and untested commits never reach users automatically. Its inference story is equally deliberate: one encoder pass, repeated single-prefix decoder expansion, conservative context windowing, safe joint-answer splitting, word-preserving polish, and targeted glossary replacement.

Configuration stays in a private fork-scoped store, avoiding upstream sync contamination, while `StateFlow` ensures every UI and reader observes one consistent setting. Page refresh is deferred while settings are open, guarded against concurrent transitions, and keyed by provider, model, context window, terms revision, text-fix revision, cache-clear revision, target language, and related services.

The principal operational trade-off is context and beam width. Enabling prior sentences helps dropped Mandarin subjects but doubles per-sentence time on several measured devices and raises the likelihood of malformed joint replies. Increasing beam width improves global token selection but grows latency and memory by nearly the factor of beam width. For production reading, keeping context disabled and beam width at four gives the intended balance; developers should verify any model or decoding change through the fixed sentence list and confirm that both standalone and joint outputs remain deterministic.

Cross-reference the Translation chapter to see how `MoxhiTranslationService` plugs into the shared translator factory, service registry, batch queue, and result view. From the reader’s perspective, the Moxhi path behaves like any other translator: it accepts language pairs and batches of text, returns localized answers, participates in translation caching, and responds to the same page-refresh signals. What differs is entirely inside the package: the cost of a sentence comes from disk-backed ONNX graphs rather than network bandwidth, and correctness depends on checkpointed files, tokenizer integrity, and careful output validation.