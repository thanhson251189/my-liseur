# Benchmark Tools, Text Converter & Simplified Container

<cite>
**Referenced Files in This Document**
- [MoxhiBenchmark.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt)
- [MoxhiCompare.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiCompare.kt)
- [MoxhiTextConverter.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt)
- [MoxhiSimplifiedContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSimplifiedContainer.kt)
- [MoxhiTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt)
- [MoxhiPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt)
- [README.md](file://README.md)
- [docs/fork/moxhimt.md](file://docs/fork/moxhimt.md)
- [MY_CHANGES.md](file://MY_CHANGES.md)
- [trad_simp.txt](file://app/src/main/assets/mymoxhimt/trad_simp.txt)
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
This document explains the auxiliary tooling under `mymoxhimt` that supports development, verification, and display logic for the on-device Chinese-to-Vietnamese translation feature:

- **`MoxhiBenchmark`** — a deterministic speed test over a fixed sentence list. It measures one result per downloaded model set (alone time, joint-with-context time, disk size in MB, and how many times the context window was rejected), accumulates them as state, and reports results to logcat and the Compose dialog row.
- **`MoxhiCompare`** — a reader-side comparison view. A selected passage is translated through every whole-on-disk model set, shown one under another, and lets the reader pick a set to switch to. It is driven from the selection sheet via a fork hook.
- **`MoxhiTextConverter`** + **`MoxhiSimplifiedContainer`** — the conversion path that detects whether an EPUB's script is Traditional Chinese and, if so, renders Simplified Chinese on screen without modifying the original file. The simplified container holds the transformed text blob used by both reading and translation.

The goal is to make these tools reproducible, interpretable, and easy to extend: adding a new language pair to the converter means only extending the mapping; running the benchmark twice verifies stability; and comparing output against a known-good translation guides model revisions before commit.

**Section sources**
- [docs/fork/moxhimt.md](file://docs/fork/moxhimt.md)
- [README.md](file://README.md)
- [MY_CHANGES.md](file://MY_CHANGES.md)

## Project Structure
All components live under a single package within the app source tree. The table below maps each concern to its owning file.

```mermaid
graph TB
    subgraph "mymoxhimt"
        Benchmark["MoxhiBenchmark<br/>(fixed sentences, per-set timing)"]
        Compare["MoxhiCompare<br/>(passage across all sets)"]
        Converter["MoxhiTextConverter<br/>(char map, HTML pass-through)"]
        Detect["MoxhiScriptDetect<br/>(shouldConvert decision)"]
        Container["MoxhiSimplifiedContainer<br/>(wrapped Container<Resource>)"]
        Service["MoxhiTranslationService<br/>(session lock, state, compare cache)"]
        Pref["MoxhiPreferences<br/>(model choice, simplifyReading)"]
        Asset["trad_simp.txt<br/>(Traditional → Simplified map)"]
    end

    Convertor --> Asset
    Detect --> Converter
    Container --> Converter
    Container --> Detect
    Benchmark --> Service
    Compare --> Service
    Pref --> Container
```

**Diagram sources**
- [MoxhiBenchmark.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt)
- [MoxhiCompare.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiCompare.kt)
- [MoxhiTextConverter.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt)
- [MoxhiSimplifiedContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSimplifiedContainer.kt)
- [MoxhiTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt)
- [MoxhiPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt)
- [trad_simp.txt](file://app/src/main/assets/mymoxhimt/trad_simp.txt)

**Section sources**
- [MoxhiBenchmark.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt)
- [MoxhiCompare.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiCompare.kt)
- [MoxhiTextConverter.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt)
- [MoxhiSimplifiedContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSimplifiedContainer.kt)

## Core Components
Four components form the backbone of this documentation objective.

### MoxhiBenchmark
- A fixed `SENTENCES` list of 16 Chinese web-novel sentences (short block plus four deliberately hard ones: long, clause-chained, quote-heavy, name-heavy). The last three of the short block form a single story slice (name → complete sentence → subject-dropped sentence) so a decoding change is judged where it matters most. The final sample contains a Latin word (`iPhone`) so terms added from a keyboard are visible end to end.
- `Result(set, aloneMs, jointMs, diskMb, misplits)` — one row per downloaded set: median alone time, median joint time, disk size in megabytes, and number of sentences whose joint answer equaled the alone answer (meaning the model refused the context window).
- `MEASURED` baseline on a Samsung SM-G991B (Exynos 2100, Android 15): two full passes thirteen minutes apart agreed within ~3%, which is why the picker quotes one rounded number per line.

### MoxhiCompare
- Sends a single selected passage to every whole-on-disk model set and displays outcomes (`Waiting`, `Busy`, `Done(text)`, `Failed`) stacked vertically.
- Runs sets sequentially — never two sessions at once — because the service holds the inference mutex. The user can confirm use of any produced translation and immediately `switchModelAsync`.

### MoxhiTextConverter
- One-character-per-character map applied over raw HTML bytes, skipping tags, comments, CDATA, and `<script>`/`<style>` bodies. Because each replacement is one char for one char, page length and the reader's positions/selectors stay aligned.
- `parseMap` reads the asset's `trad simp` lines, skipping comments and malformed lines.

### MoxhiSimplifiedContainer
- A `Container<Resource>` decorator that returns the original bytes for everything except `.html/.xhtml/.htm`, which are decoded with the declared charset, converted via `convertHtml`, and re-encoded with the same charset.
- `wrapIfTraditional` decides whether wrapping happens, using `MoxhiScriptDetect.shouldConvert` on declared languages and a sampled text body. The book file is never touched.

**Section sources**
- [MoxhiBenchmark.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt)
- [MoxhiCompare.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiCompare.kt)
- [MoxhiTextConverter.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt)
- [MoxhiSimplifiedContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSimplifiedContainer.kt)

## Architecture Overview
The benchmark and comparator share one runtime contract: `runMoxhiBenchmark` and `MoxhiCompareAction` both call through `MoxhiTranslationService`, which serializes access to the ONNX graph with an `inference` mutex and holds exactly one active translator session.

```mermaid
sequenceDiagram
    participant User as "Reader / Settings Row"
    participant UI as "MoxhiBenchmarkDialog / MoxhiCompareAction"
    participant Svc as "MoxhiTranslationService"
    participant Set as "MoxhiModelSet"
    participant Trans as "MoxhiOnnxTranslator"

    User->>UI: open Speed test or choose passage
    UI->>Svc: startBenchmark() / translateWith(set, passage)
    Svc->>Svc: acquire inference.withLock()
    alt benchmark path
        Svc->>Svc: withModelSession(set) { }
        loop for each sentence
            Svc->>Trans: translate(sentence, prevSentence?)
            Trans-->>Svc: answer
        end
        Svc-->>UI: MoxhiBenchmarkState.Done(results)
    else compare path
        loop for each downloaded set
            Svc->>Trans: translate(passage)
            Trans-->>Svc: answer
        end
        Svc-->>UI: MoxhiCompareOutcome.Done(text) per set
    end
    Svc->>Svc: release lock / hold session closed when done
```

**Diagram sources**
- [MoxhiTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt)
- [MoxhiBenchmark.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt)
- [MoxhiCompare.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiCompare.kt)

## Detailed Component Analysis

### MoxhiBenchmark: fixed list, per-family timings, accumulation, reporting
The fixed sentence list exists specifically to make model sets comparable against each other and to make a rerun after a model change comparable over time. Nothing here touches the saved sentence cache; the raw call is `translateWith`, and because every run holds the service's inference lock, two model sessions never work at once and a measurement never overlaps a reader's own translation.

Timing collection inside `runMoxhiBenchmark`:
1. Warm the set on its first sentence so what is measured is sentence work, not the model read off storage.
2. For every sentence, measure elapsed milliseconds around a solo call → `alone`.
3. If there is a previous sentence, measure a second call passing it as context → `joint`.
4. If `withContext == answer`, increment `misplits` — the model refused the window (the alone run is deterministic, so identical output means the context window was not accepted).
5. Memory is intentionally not measured here: the native high-water mark is process-wide, and the first set loads before anything is compared, so per-model figures would be misleading. Disk size comes from `downloadedBytes() / (1024*1024)`.
6. `median()` sorts and takes the middle value (averaging the two halves for even lengths).

Results are accumulated into `MoxhiBenchmarkState.Running(done, total)` during the run and finally `MoxhiBenchmarkState.Done(results)`. The dialog collects `done`/`total` via `collectAsState`, keeps the screen on while running, and dismisses only when finished. Results are also logged under the `moxhi-bench` tag per sentence and once per set, covering `set`, `at`, `alone`, `joint`, `aloneMs`, `jointMs`, `diskMb`, and `misplits`.

How to interpret the median-vs-second-run delta: the documentation records two runs thirteen minutes apart on the same phone agreeing within ~3%. That is the acceptance threshold — a drift beyond that range usually points to thermal throttling or a model change rather than normal variance. Always let the phone cool between runs; a fourth run back-to-back reads a third slower than the first.

```mermaid
flowchart TD
    Start(["runMoxhiBenchmark(entry)"]) --> Sets["service.downloadedSets()"]
    Sets --> FirstWarm["warm translate(firstSentence)"]
    FirstWarm --> Loop["for each sentence i"]
    Loop --> Alone["measure alone = translate(sentence)"]
    Alone --> Progress["onProgress(++done, total)"]
    Progress --> HasPrev{"has prev sentence?"}
    HasPrev -->|No| Next["next sentence"]
    HasPrev -->|Yes| Joint["measure joint = translate(sentence, prev)"]
    Joint --> Equal{"joint == alone?"}
    Equal -->|Yes| Misplit["misplits++"]
    Equal -->|No| DoneAlone["record joint"]
    Misplit --> DoneAlone
    DoneAlone --> Next
    Next --> More{"more sentences?"}
    More -->|Yes| Loop
    More -->|No| Median["alone.median(), joint.median()"]
    Median --> Result["Result(set, aloneMs, jointMs, diskMb, misplits)"]
    Result --> Done(["collect into MoxhiBenchmarkState.Done"])
```

**Diagram sources**
- [MoxhiBenchmark.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt)

**Section sources**
- [MoxhiBenchmark.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt)
- [MoxhiTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt)

### MoxhiCompare: comparing translated output against a ground-truth reference
`MoxhiCompareAction` builds its set list off the recomposition thread by asking the filesystem through `service.downloadedSets()`, gated on `diskRevision`. When fewer than two sets are present, the button stays disabled and a message advises downloading a second model. Otherwise a dialog opens.

Inside the dialog:
- Each set produces a `MoxhiCompareOutcome` via `results[set] = ... try { MoxhiCompareOutcome.Done(service.translateWith(set, passage)) } catch (CancellationException) { remove set } catch (_: Exception) { Failed }`.
- Cancellation removes the entry so a cancelled row does not linger; failure shows an error string.
- `compareCacheFor(passage)` resets per passage, keyed on `(service, passage)` — so the same passage across recompositions is cached, but switching passages invalidates it.
- A confirmation dialog calls `service.switchModelAsync(wanted)` to apply the chosen model atomically.

What diff metrics it computes: the comparison itself is side-by-side rendering rather than a numeric metric; the useful metrics are the numbers reported by the benchmark. `disagree rate` is expressed informally as `misplits / len(sentences)` (how often the context window was refused), and `drift` is the ratio of the second-run median to the first-run median, documented as roughly 3% on stable hardware. These two figures guide decisions before committing a new model revision: if the new revision raises misplits or shifts medians beyond the ~3% expectation, it needs closer inspection.

```mermaid
classDiagram
    class MoxhiCompareOutcome {
        <<sealed>>
    }
    class Waiting
    class Busy
    class Done {
        +string text
    }
    class Failed
    MoxhiCompareOutcome <|-- Waiting
    MoxhiCompareOutcome <|-- Busy
    MoxhiCompareOutcome <|-- Done
    MoxhiCompareOutcome <|-- Failed
```

**Diagram sources**
- [MoxhiCompare.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiCompare.kt)

**Section sources**
- [MoxhiCompare.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiCompare.kt)

### MoxhiTextConverter and MoxhiSimplifiedContainer: traditional-to-simplified conversion path
`MoxhiTextConverter.convertHtml` walks raw HTML character by character:
- Inside `rawTag` (a `<script>`/`<style>` body), copy everything up to the closing tag unmodified.
- Non-`<` characters are mapped through the character map (`map[char] ?: char`).
- Comments (`<!-- ... -->`) and CDATA (`<![CDATA[ ... ]]>`) are copied verbatim.
- Tags are scanned until `>`; attribute values are handled so a stray `>` inside a quoted value does not terminate the tag early. Self-closing and closing tags are detected; only opening `<script>`/`<style>` begin a `rawTag` region.
- Every replacement is one char for one char, preserving page length and positional selectors.

`MoxhiScriptDetect.shouldConvert(declared, sampleTradChars)`:
- Parse each language tag such as `zh-Hant` or `zh-CN` or `zh-TW`; normalize underscores to hyphens.
- Any declared `hant` script or `TW`/`HK`/`MO` region ⇒ immediate conversion.
- For all other Chinese books, fall back to the sample count: `sampleTradChars >= MIN_TRAD_CHARS` (currently 4).

`MoxhiScriptConversion.wrapIfTraditional(container, manifest, job, webNovelContainer)`:
- If `simplifyReading` preference is off, return the container unchanged.
- Declared traditional ⇒ wrap eagerly.
- Declared non-traditional ⇒ no sample is enough to skip (`Int.MAX_VALUE` cannot satisfy the threshold).
- Otherwise scan up to `MAX_SAMPLE_FILES` links, strip `<head>/<script>/<style>` and all tags, sample up to `SAMPLE_CHARS`, and count traditional chars via `converter.tradCharCount`.
- For uncached web novels with generic `zh` metadata, wrap eagerly so on-demand chapters still simplify when fetched.
- Wrap only if the decision says yes; otherwise return the plain container.

`MoxhiSimplifiedContainer` wraps `Container<Resource>`:
- `entries` delegates directly.
- `get(url)` checks `isHtml(path)` — ends with `.xhtml`, `.html`, or `.htm` (query/hash stripped, lowercased). Non-HTML resources pass through untouched.
- For HTML, decode with `decodeHtmlBytes` (preserving the declared charset via XML `encoding=`, `<meta charset>`, or BOM detection), convert via `convertHtml`, then encode back with the original charset.

Why rendering goes through the converter (to keep the on-disk file unchanged):
- Conversion is applied at read time, transforming a byte string on the fly. No write path touches the book archive, so backups, imports, and the app's own library index remain consistent with the publisher's original content.
- Because the transformation preserves length, the reader's scroll position, highlight range, and selection remain valid across orientation changes and redraws — they never refer to a modified file.

How the container serializes so it survives rotation and recreation:
- The container instance is held on the `WebNovelContainer` passed into `wrapIfTraditional` from `ReaderViewModel`/`WholeBookPublication`. Rotation recreates the reader composable, which re-wraps with the same underlying container. The conversion map (`MoxhiTextConverter`) is derived lazily from the `trad_simp.txt` asset and rebuilt per book if needed, so stateless behavior survives recreation. `MoxhiScriptConversion` is instantiated once per `Context` and carries only preferences and the lazy converter — no mutable per-page state that could drift across rotations.

```mermaid
classDiagram
    class MoxhiTextConverter {
        -Map~Char,Char~ map
        +convertText(text) String
        +convertHtml(html) String
        +tradCharCount(text) Int
        +parseMap(text) Map~Char,Char~
    }
    class MoxhiScriptDetect {
        -Set~String~ TRADITIONAL_REGIONS
        +MIN_TRAD_CHARS int
        +shouldConvert(declared, sampleTradChars) bool
    }
    class MoxhiScriptConversion {
        -MoxhiTextConverter converter
        +wrapIfTraditional(container, manifest, job, webNovelContainer) Container
        -stripHtmlMarkup(html) String
    }
    class MoxhiSimplifiedContainer {
        -Container~Resource~ delegate
        -MoxhiTextConverter converter
        +entries Set~Url~
        +get(url) Resource?
        +close() void
        -isHtml(url) bool
    }
    MoxhiScriptConversion --> MoxhiTextConverter : "uses"
    MoxhiScriptConversion --> MoxhiScriptDetect : "decides"
    MoxhiSimplifiedContainer --> MoxhiTextConverter : "converts text nodes"
```

**Diagram sources**
- [MoxhiTextConverter.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt)
- [MoxhiSimplifiedContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSimplifiedContainer.kt)

**Section sources**
- [MoxhiTextConverter.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt)
- [MoxhiSimplifiedContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSimplifiedContainer.kt)

### End-to-end flow: from EPUB download to simplified display and translation
```mermaid
flowchart TD
    OpenEPUB["Open EPUB"] --> Manifest["read manifest.languages + readingOrder"]
    Manifest --> Detect{"declared hant or TW/HK/MO?"}
    Detect -->|Yes| Wrap["wrapIfTraditional → MoxhiSimplifiedContainer"]
    Detect -->|No| Sample["strip head/script/style + tags,<br/>sample ≤ SAMPLE_CHARS"]
    Sample --> Count["count traditional chars"]
    Count --> Decide{"≥ MIN_TRAD_CHARS?"}
    Decide -->|Yes| Wrap
    Decide -->|No| Plain["use original Container<Resource>"]
    Wrap --> Reader["ReaderScreen renders"]
    Plain --> Reader
    Reader --> Convert{"HTML resource?"}
    Convert -->|Yes| ConvertH["decodeHtmlBytes → convertHtml → re-encode"]
    Convert -->|No| Pass["pass bytes through"]
    ConvertH --> Page["page with Simplified characters, original unchanged"]
    Pass --> Page
    Page --> Translate["MoxhiBenchmark / MoxhiCompare<br/>via MoxhiTranslationService"]
```

**Diagram sources**
- [MoxhiSimplifiedContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSimplifiedContainer.kt)
- [MoxhiTextConverter.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt)
- [MoxhiBenchmark.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt)
- [MoxhiCompare.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiCompare.kt)
- [MoxhiTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt)

## Dependency Analysis
Three cross-repository dependencies matter for correctness:

1. **`moxhimit-tokenizer`**: conversion depends on correct token boundaries. The tokenizer converts Chinese text into integer codes (NFKC normalization, whitespace split, BPE merges up to 22,585 pairs, UTF-8 byte fallback, `</s>` termination) and decodes model output back into Vietnamese tokens. If tokenizer boundaries shift, benchmark medians and `misplits` both shift — so always re-run the benchmark after any tokenizer or decoder change.
2. **`moxhimit-inference-and-decoding`**: the benchmark measures exactly the same decoder path users experience — encoder once, decoder step-by-step with no KV cache, merged vs split graph handling including `keep_ids` trimming. A change in beam width, graph type detection, or `trim_meta.json` interpretation changes both latency and the refuse rate.
3. **`trad_simp.txt`**: the conversion map is the only data input for `MoxhiTextConverter.parseMap`. Adding entries must preserve the single-char-each-side invariant; malformed or multi-char rows are silently skipped.

```mermaid
graph LR
    Tokenizer["tokenizer<br/>(Chinese→codes)"] --> Decoder["ONNX decoder<br/>(beam search)"]
    Decoder --> Polish["post-process<br/>(sentence splitting, tail rule)"]
    Polish --> Translator["MoxhiOnnxTranslator<br/>(single-session, locked)"]
    Map["trad_simp.txt"] --> Converter["MoxhiTextConverter"]
    Converter --> Container["MoxhiSimplifiedContainer"]
    Benchmark["MoxhiBenchmark"] --> Translator
    Compare["MoxhiCompare"] --> Translator
```

**Diagram sources**
- [MoxhiTextConverter.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt)
- [MoxhiSimplifiedContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSimplifiedContainer.kt)
- [MoxhiTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt)

**Section sources**
- [MoxhiBenchmark.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt)
- [MoxhiTextConverter.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTextConverter.kt)
- [MoxhiTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt)

## Performance Considerations
- **Thermal effect**: a fourth run back-to-back measures roughly a third slower than the first. Let the device cool between runs; record ambient conditions alongside medians.
- **Per-model memory is misleading**: `runMoxhiBenchmark` explicitly does not measure native heap high-water marks per set because the first set loads before comparisons, making later sets appear to report zero. Use file size (`diskMb`) as the proxy.
- **Context window cost**: turning on `contextWindow` can roughly double page translation time and makes about a third of sentences pay for a retry when the window refuser splits incorrectly. On the tested device the default remains off.
- **Tokenizer/boundaries dominate variance**: any tokenizer or beam-search change will move both `aloneMs`/`jointMs` and `misplits`. Run the benchmark twice on the same device and require agreement within ~3% to treat the numbers as stable.
- **Disk I/O warm-up**: the first call per set is a deliberate warm-up so measurements reflect sentence work, not graph loading.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
Common pitfalls and their fixes:

- **Using a non-fixed sentence set makes numbers unreproducible.** `MoxhiBenchmark.SENTENCES` must stay ordered and adjacent (the subject-dropped sentence must follow the subject-complete one) because the order is load-bearing. Changing the sentence set changes the ruler; old numbers cannot be compared to new ones.
- **Confusing simplification errors with translation errors when comparing output.** The comparison UI shows translations rendered through `MoxhiDialogueText.annotated`, which applies italic dialogue formatting. Simplification affects the *display*, whereas translation issues come from the model or tokenizer. When judging a revision, isolate by running the benchmark on the fixed list (which bypasses simplification entirely) and inspect the logcat `moxhi-bench` lines for `alone` vs `joint`.
- **Speed test measuring wrong models or inflated times.** Historically, `translateWith` kept a session only for the selected set, so other sets re-read ONNX files per sentence. The fix adds `withModelSession` — one session per set for the whole run — and only increments `misplits` when a previous sentence exists (`at > 0`). Verify you are on the version with these changes.
- **Speed test losing progress on rotation.** State moved from `LaunchedEffect` into `benchmarkState` on the service, and the dialog uses `rememberSaveable`. If you see restarts after rotation, confirm `startBenchmark`/`stopBenchmark` are paired and the state flow is emitted correctly.
- **Context-split failures causing double translation.** A sentence may be retried when the window refuser returns a different answer shape. The tail rule requires the final chunk to contain text and to end with a punctuation mark (including bracket close); if the splitter fails, the sentence is retried alone, costing roughly the price of one extra run (~2 s on the tested device).
- **Model checksum mismatch.** `MoxhiDownloadService` refuses to install bytes unless every file's size and SHA-256 match the pinned versions, backing up `.meta`/`.bak` and swapping atomically. A mismatch aborts the install and leaves the previous version intact — do not assume a failed download corrupts the app.

**Section sources**
- [MoxhiBenchmark.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBenchmark.kt)
- [MoxhiCompare.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiCompare.kt)
- [MY_CHANGES.md](file://MY_CHANGES.md)
- [docs/fork/moxhimt.md](file://docs/fork/moxhimt.md)

## Conclusion
The `mymoxhimt` auxiliary tooling forms a tight loop: a deterministic benchmark proves model changes behave within the expected ~3% band, a side-by-side comparator surfaces which voice handles a given passage best, and a transparent conversion path presents Simplified Chinese without ever touching the original file. Keeping the sentence set fixed, cooling the device between runs, separating simplification artifacts from translation defects, and trusting the service-level session lock are the keys to trustworthy results.

[No sources needed since this section summarizes without analyzing specific files]