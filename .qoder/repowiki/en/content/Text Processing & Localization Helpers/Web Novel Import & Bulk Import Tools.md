# Web Novel Import & Bulk Import Tools

<cite>
**Referenced Files in This Document**
- [ImportController.kt](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt)
- [ImportModels.kt](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportModels.kt)
- [ImportTextDecoder.kt](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportTextDecoder.kt)
- [ImportDocumentParser.kt](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportDocumentParser.kt)
- [ImportChapterSplitter.kt](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportChapterSplitter.kt)
- [ImportCleaner.kt](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportCleaner.kt)
- [ImportEpubBuilder.kt](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportEpubBuilder.kt)
- [ImportScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportScreen.kt)
- [myimport.md](file://docs/fork/myimport.md)
- [mywebnovel.md](file://docs/fork/mywebnovel.md)
- [Routes.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt)
- [LibraryScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt)
- [MainActivity.kt](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt)
- [ImportCleanerTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/myimport/ImportCleanerTest.kt)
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

The `myimport` module is a bulk import subsystem that turns arbitrary source material — raw text, Markdown, or HTML files — into valid EPUB 3 books that Liseur can open and read. It is a fork feature (`myimport`) that fills a gap: many web novels and fan translations are distributed as plain `.txt`, `.md`, or `.html` dumps with no table of contents, mixed encoding artifacts, repeated chapter headings, and web-site advertisements interleaved between chapters. Liseur only opens EPUBs natively, so this pipeline converts whatever the user picks into a well-formed EPUB and shelves it through the same path used by all other import sources.

The pipeline is orchestrated by a single process-wide controller (`ImportController`, exposed via the `MyImport` singleton), which drives five stages:

- **Decode** (`ImportTextDecoder`): detect and normalize character encoding (BOM, UTF-8 strict, UTF-16 without BOM, GB18030, Big5).
- **Parse** (`ImportDocumentParser`): classify the file format (TXT / Markdown / HTML), strip inline Markdown markers, flatten HTML to text while converting `<h1>`–`<h3>` into heading lines.
- **Split** (`ImportChapterSplitter`): cut the raw text into chapters using heuristics (`第X章`, `Chapter N`, Markdown `#` headings) or an explicit user-provided regular expression; fall back to fixed-size parts when no headings are found.
- **Clean** (`ImportCleaner`): deduplicate chapters, remove repeated title echoes and known/ad-style ad lines detected either by pattern or by statistics across chapters.
- **Build** (`ImportEpubBuilder`): assemble an EPUB 3 package with manifest, spine entries, nav.xhtml, NCX table of contents, one XHTML page per chapter, deterministic `dc:identifier` and stable chapter hrefs.

The finished EPUB is handed to the existing library layer through `LocalLibraryRepository.importExternalBook`, so imported books participate fully in translation, TTS, `mytextfix`, MoxhiMT, reading positions, and bookmarks. A Compose UI (`ImportScreen`) mediates file selection, preview, validation errors, cancellation, progress reporting, and the final "Add to shelf" action.

## Project Structure

All implementation lives under `app/src/main/kotlin/com/chmouel/liseur/myimport/`, with tests under `app/src/test/kotlin/com/chmouel/liseur/myimport/`. The module deliberately has no dependency on Android network stacks or on the `mywebnovel` builder — it is a self-contained JVM- and Android-compatible string-and-file processor.

```mermaid
graph TB
    subgraph "UI Layer"
        Screen["ImportScreen<br/>(Compose UI)"]
        SettingsRow["ImportSettingsRow<br/>(Settings entry)"]
    end

    subgraph "Orchestration"
        Controller["ImportController<br/>(state machine + scope)"]
        Singleton["MyImport<br/>(process-wide singleton)"]
        Prefs["ImportPreferences<br/>(SharedPreferences + StateFlow)"]
    end

    subgraph "Pipeline Stages"
        Decoder["ImportTextDecoder<br/>encoding detection"]
        Parser["ImportDocumentParser<br/>format classification"]
        Splitter["ImportChapterSplitter<br/>heading detection & split"]
        Cleaner["ImportCleaner<br/>dedup, ads, echo"]
        Builder["ImportEpubBuilder<br/>EPUB 3 assembly"]
    end

    subgraph "Persistence & Library"
        FileOps["filesDir / myimport/<sha256>.epub"]
        LibRepo["LocalLibraryRepository.importExternalBook"]
    end

    Screen --> Controller
    SettingsRow --> Prefs
    Screen --> Prefs
    Controller --> Decoder
    Controller --> Parser
    Controller --> Splitter
    Controller --> Cleaner
    Controller --> Builder
    Controller --> LibRepo
    Controller --> Prefs
    Singleton -.-> Controller
    Builder --> FileOps
    LibRepo --> FileOps
```

**Diagram sources**
- [ImportScreen.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportScreen.kt#L1-L200)
- [ImportController.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L1-L120)
- [ImportEpubBuilder.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportEpubBuilder.kt#L1-L60)

**Section sources**
- [ImportController.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L1-L50)
- [myimport.md:1-60](file://docs/fork/myimport.md#L1-L60)

## Core Components

### ImportModels — shared data model

The `myimport` package uses a small set of internal data classes and sealed interfaces to describe state and errors. They live in a single file so every stage compiles against the same contract without pulling in Android types where possible.

| Type | Role | Key fields / values |
|---|---|---|
| `SplitChapter` | One decoded chapter | `title`, `text` |
| `ImportFormat` | Detected input kind | `TXT`, `MARKDOWN`, `HTML` |
| `ParsedDocument` | Decoded + classified result | `text`, `charsetName`, `format`, `titleFromFile`, `titleFromContent` |
| `ImportError` | Validation failure reasons | `EMPTY`, `TOO_LARGE`, `UNREADABLE`, `NO_TEXT`, `UNSUPPORTED`, `BAD_PATTERN`, `TOO_MANY_CHAPTERS`, `FAILED` |
| `ImportException` | Checked exception carrying error + detail + cause | extends `Exception` |
| `ImportStep` | Progress milestones | `READING`, `PARSING`, `BUILDING`, `SHELVING` |
| `ImportState` | Seal hierarchy consumed by `ImportScreen` | `Idle`, `Working(step)`, `Preview(...)`, `Importing(step)`, `Done(title)`, `Failed(error, detail)` |

The `Preview` variant is the most informative: it holds the original `uri`, resolved `charset`, both detected title and author, detected language code, the chapter list, the optional custom chapter pattern, any pattern syntax error, the explicitly requested charset, and the cleaning `ImportCleanStats`. This is why rotation does not lose a running parse — the controller keeps the latest successful `Preview` in memory and re-exposes it.

**Section sources**
- [ImportModels.kt:1-66](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportModels.kt#L1-L66)

### ImportController — lifecycle and command surface

`ImportController` runs exactly one operation at a time on an IO dispatcher inside a `SupervisorJob`-backed `CoroutineScope`. Its public surface is intentionally small:

- `preview(uri, charset?, pattern?)` — reads the file, decodes, parses, detects metadata, splits, cleans, and settles into `ImportState.Preview`. It also accepts an optional user-supplied regex and a forced charset override.
- `reclean()` — re-runs only the cleaning pass over the already-parsed `rawPreview` when cleanup toggles change.
- `importNow(title, author, language)` — builds the EPUB, writes it atomically to `files/myimport/<sha256>.epub`, then calls `libraryRepository.importExternalBook` and moves to `Done` or `Failed`.
- `retry()` — replays whichever operation failed last (preview or import).
- `cancel()` — cancels the running job and restores the previous screen state; special-cases the shelve step so a cancel never leaves a partially shelved book looking cancelled.
- `reset()` — tears everything down to `Idle`.

The controller tracks `lastPreviewRequest`, `lastImportRequest`, `lastPreviewState`, `rawPreview`, `reparseFallback`, and `importFallback` as `@Volatile` fields so that a screen rotation reconstructs the exact same flow from saved state rather than restarting. `lastAction` distinguishes whether the last failing attempt was a preview or an import, which `retry()` uses to choose the correct replay.

A notable constraint checked early in `readAll`: the stream is read in 64 KiB buffers and aborted as soon as the accumulated byte count exceeds `ImportTextDecoder.MAX_BYTES` (64 MiB). Any other I/O exception is wrapped into `ImportException(ImportError.UNREADABLE, ...)`, preserving the original cause.

**Section sources**
- [ImportController.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L1-L120)
- [ImportController.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L120-L200)
- [ImportController.kt:201-385](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L201-L385)

### ImportTextDecoder — encoding normalization

`ImportTextDecoder.decode(bytes, forced)` implements a layered detection cascade:

1. If `forced` is supplied, use it directly (fall back to UTF-8 if unknown).
2. Detect a UTF-8, UTF-16LE, or UTF-16BE BOM and decode accordingly.
3. Try strict UTF-8 decoding with `MalformedInputAction.REPORT` / `UnmappableCharacterAction.REPORT`; on success, done.
4. Detect UTF-16 without BOM by scanning the first up to 4096 bytes for null-byte distribution (even vs odd position).
5. Score the two plausible Chinese encodings — GB18030 and Big5 — over the first `PROBE_BYTES` (512 KiB) using a plausibility score based on the fraction of very common Chinese characters, then decode the whole buffer with the better decoder.

Key constants: `MAX_BYTES = 64 MiB`, `offered = ["UTF-8", "GB18030", "Big5", "UTF-16LE", "UTF-16BE"]`, `PROBE_BYTES = 512 * 1024`, `UTF16_MIN_PLAUSIBILITY = 0.92`. The `plausibility(text)` method counts letters and how many fall into a hand-curated set of high-frequency CJK glyphs to score a decoded string.

The class deliberately avoids decoding an entire large book twice just to pick an encoding — only the probe prefix is decoded bilaterally.

**Section sources**
- [ImportTextDecoder.kt:1-184](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportTextDecoder.kt#L1-L184)

### ImportDocumentParser — format classification and language detection

`ImportDocumentParser.parse(bytes, fileName, mime, forcedCharset)` returns a `ParsedDocument`. Format classification (`formatOf`) inspects the lowercase filename extension first (`txt`/`text` → TXT, `md`/`markdown`/`mdown` → MARKDOWN, `html`/`htm`/`xhtml` → HTML), then falls back to the MIME type (`*markdown*`, `*html*`, `text/*`). Unsupported types throw `ImportError.UNSUPPORTED`.

- **HTML**: parsed with Jsoup; the document `<title>` becomes `titleFromContent`; the body is walked recursively, headings `h1`–`h3` become `# ...` lines, block elements get blank-line separators, scripts/styles/head/noscript/template are skipped, and `br` produces a newline.
- **Markdown**: heading lines (starting with `#`) are preserved for the splitter; all other inline markers are stripped — images, links, backticks, double-single-asterisk bold, underscore bold, single asterisk/emphasis, strikethrough, quoted lines, and bullet prefixes.
- **TXT**: passed through verbatim.

`detectLanguage(sample)` counts CJK, kana, hangul, Latin, and Vietnamese glyphs in the first 200,000 characters and applies conservative thresholds: Japanese is only reported when kana significantly outweigh CJK (or CJK is absent); Korean requires a similar dominance ratio relative to CJK plus kana; otherwise CJK majority → `zh`, Vietnamese → `vi`, else `en`. `KANA` is restricted to hiragana `3041..3096` and katakana `30A1..30FA` so that the prolonged sound mark `ー` (U+30FC) and middle dot `・` do not accidentally vote for Japanese — a documented fix that prevents a Chinese novel from being tagged `ja` and then rejected by MT backends.

`firstMarkdownHeading` extracts the first `# Heading` line as a candidate title.

**Section sources**
- [ImportDocumentParser.kt:1-188](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportDocumentParser.kt#L1-L188)

### ImportChapterSplitter — heading detection and paragraphization

`ImportChapterSplitter` is pure-JVM and contains all heuristics for turning flat prose into chapters.

Constants: `MAX_CHAPTERS = 10_000`, `MAX_TITLE = 200`, `DEFAULT_PART_CHARS = 20_000`.

`split(text, custom, markdown, maxPartChars, preambleLabel, partLabel)`:

- Normalizes `\r\n`/`\r` to `\n`, then iterates lines collecting headings. Each candidate line must be short enough and match either a Markdown heading (when `markdown` is true), the user's custom regex (matched from the start of the trimmed line, up to 120 chars), or one of the built-in auto patterns.
- Auto heading patterns cover: `第[数字][章节]...`, standalone preface/epilogue titles, English `Chapter N`, and `Prologue/Epilogue/Introduction/Foreword/Afterword`.
- If no headings exist, the whole file becomes a single chapter whose text is later split into parts; if headings exist, the preamble before the first heading becomes a `preambleLabel` chapter, and each heading defines a subsequent chapter.
- Empty-chapter bodies (a heading with nothing after it) are treated as page breaks and dropped.
- Chapters longer than `maxPartChars` are chunked by paragraphs using `paragraphsOf(...)`; oversized individual paragraphs are cut at character boundaries. Every resulting part is named with a `base (n/m)` suffix.
- Splits above `MAX_CHAPTERS` throw `ImportError.TOO_MANY_CHAPTERS`; an empty result throws `ImportError.NO_TEXT`.

`paragraphsOf(text)` groups lines into paragraphs where a blank line ends one, a line ending a sentence ends one, and adjacent non-CJK lines are joined with a space (hard-wrap reconstruction). `needsSpaceBetween` refuses a space around CJK boundaries.

Metadata helpers `detectMetadata` and `stripMetadata` scan the first 80 lines for `书名：…` / `作者：…` / `Title:` / `Author:` lines, returning them and removing them from the body.

**Section sources**
- [ImportChapterSplitter.kt:1-216](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportChapterSplitter.kt#L1-L216)

### ImportCleaner — junk removal pipeline

`ImportCleaner.clean(chapters, options)` runs a configurable ordered pass of five rules:

1. **Title echo** (`titleEcho`): within the first few non-empty lines of each chapter, drop lines that equal the normalized chapter title (case-insensitive), falling back to the first non-empty line as reference when there is no title. Dropped only within the first `MAX_TITLE_ECHO_LINES` (4) non-empty lines.
2. **Ads by pattern** (`adsByPattern`): drop lines ≤200 chars matching a known URL/domains/pattern list (Chinese/Vietnamese/English/Japanese/Korean phrases and garbled-font substrings containing `??`), excluding ordinary prose with legitimate question marks.
3. **Ads by statistics** (`adsRepeated`): skip entirely if fewer than `MIN_REPEAT_CHAPTERS` (3) chapters; collect lines ≥ `MIN_AD_LINE_CHARS` (12) chars that appear in at least `MIN_REPEAT_RATIO` (0.5) of chapters and in ≥ `MIN_REPEAT_CHAPTERS` of them; drop those lines from every chapter.
4. **Empty chapters after cleanup**: drop chapters that became blank.
5. **Duplicates** (`duplicates`): group by normalized-lowercased title key and keep only the first chapter with a given SHA-256 of its normalized body; same title but different content is retained. If cleanup would leave zero chapters, return the original list unchanged (never fail on a junk-only file).

Counts are accumulated into `ImportCleanStats` (`removedChapters`, `removedTitleLines`, `removedAdLines`), surfaced to the UI as a summary line in the preview header. All operations are pure-string; `ImportCleanerTest` covers disabled mode, duplicate dropping, case/whitespace invariance, title echo, known ads and garbled lines, ordinary prose preservation, statistical cleaning, threshold guards per sub-option, empty-chapter dropping, and the "everything was junk so return original" invariant.

**Section sources**
- [ImportCleaner.kt:1-306](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportCleaner.kt#L1-L306)
- [ImportCleanerTest.kt:1-172](file://app/src/test/kotlin/com/chmouel/liseur/myimport/ImportCleanerTest.kt#L1-L172)

### ImportEpubBuilder — EPUB 3 assembly

`ImportEpubBuilder.build(outputFile, identifier, title, author, language, chapters, modified)` writes an EPUB 3 to a temp file next to the target directory and replaces the target atomically:

- Writes `mimetype` as STORED (uncompressed, mandatory).
- Writes `META-INF/container.xml` pointing at `OEBPS/content.opf`.
- Writes `OEBPS/content.opf` with `unique-identifier="bookid"`, `version="3.0"`, DC metadata (identifier, title, creator when non-blank, language), `dcterms:modified`, a manifest entry for `nav`, `ncx`, and one entry per chapter (`ch_<1-based>`), and a spine with `toc="ncx"` referencing each chapter in order.
- Writes `OEBPS/nav.xhtml` with `<nav epub:type="toc">` listing every chapter label (falling back to index number).
- Writes `OEBPS/toc.ncx` with an equivalent `navMap` for legacy readers.
- Writes one `OEBPS/ch_<NNNNN>.xhtml` per chapter via `chapterHref(index)`, each a minimal XHTML document with `line-height: 1.65`, a chapter `<h1>` (when present), and paragraphs produced from `ImportChapterSplitter.paragraphsOf(...)`.
- Replaces the temp file with `Files.move(REPLACE_EXISTING, ATOMIC_MOVE)`, falling back to `REPLACE_EXISTING` only, then `renameTo`, then copy-then-delete — ensuring no partial archive is ever left on disk.

Determinism requirements: the identifier is `urn:myimport:<sha256>` where the digest is over title + author + language + all chapter titles + chapter bodies concatenated with a NUL separator; chapter hrefs are fixed by index. Both guarantee that re-importing the same source lands on the existing book rather than creating a duplicate shelf entry.

**Section sources**
- [ImportEpubBuilder.kt:1-222](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportEpubBuilder.kt#L1-L222)

## Architecture Overview

The end-to-end request/response flow for a single user action is shown below. Note the guard that forbids starting a new import while one is already `Importing`, and the fact that `retry()` and `cancel()` operate purely on saved requests/state rather than fresh parameters.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Screen as "ImportScreen"
    participant Ctl as "ImportController"
    participant Dec as "ImportTextDecoder"
    participant Par as "ImportDocumentParser"
    participant Spl as "ImportChapterSplitter"
    participant Cln as "ImportCleaner"
    participant Bld as "ImportEpubBuilder"
    participant Repo as "LocalLibraryRepository"

    User->>Screen: Choose file
    Screen->>Ctl: preview(uri)
    Ctl->>Ctl: _state = Working(READING)
    Ctl->>Dec: decode(bytes)
    Dec-->>Ctl: Decoded(text, charset)
    Ctl->>Ctl: _state = Working(PARSING)
    Ctl->>Par: parse(bytes, displayName, mime, charset)
    Par-->>Ctl: ParsedDocument
    Ctl->>Spl: detectMetadata + stripMetadata + split
    Spl-->>Ctl: List<SplitChapter>
    Ctl->>Cln: clean(chapters, options)
    Cln-->>Ctl: ImportCleanResult(stats)
    Ctl->>Screen: state = Preview(...)

    User->>Screen: Click Add to shelf
    Screen->>Ctl: importNow(title, author, language)
    Ctl->>Ctl: _state = Importing(BUILDING)
    Ctl->>Bld: build(file, identifier, chapters)
    Bld-->>Ctl: EPUB written atomically
    Ctl->>Ctl: _state = Importing(SHELVING)
    Ctl->>Repo: importExternalBook(file://...)
    Repo-->>Ctl: book?
    Ctl->>Screen: state = Done(title) or Failed(...)

    User->>Ctl: retry() or cancel()
    Ctl-->>Screen: Replay preview/import or restore Idle
```

**Diagram sources**
- [ImportController.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L1-L120)
- [ImportController.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L120-L200)
- [ImportEpubBuilder.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportEpubBuilder.kt#L1-L60)

## Detailed Component Analysis

### ImportScreen — user flow, validation, cancellation, progress

`ImportScreen` is the Compose entry point. It obtains the controller through `MyImport.get(context)`, collects the `StateFlow<ImportState>` and `StateFlow<ImportCleanOptions>`, and wires a launcher that calls `controller.preview(uri)` for a picked `*/*` document. A `LaunchedEffect(cleanOptions)` triggers `controller.reclean()` whenever cleanup options change.

UI states rendered:

| State | Visual | Actions |
|---|---|---|
| `Idle` | File picker card, supported formats hint | Choose file |
| `CleanupCard` | `ImportCleanOptions` switches | Toggle enable/duplicates/title echo/ads pattern/ads repeated |
| `Working(step)` | Linear progress indicator + Cancel | Cancel |
| `Preview` | Header (charset, chapter pattern, repick buttons), metadata edit fields, chapter list | Change charset/pattern → re-parse; edit title/author/language → Add to shelf |
| `Importing(step)` | Progress with Cancel | Cancel (graceful through shelve) |
| `Done` | Success card with action button | Go back to library |
| `Failed` | Error card showing `failureText(error, detail)` | Retry (replays last action) or Choose another file |

Validation and error surfaces are driven by `ImportError`: unsupported format throws `UNSUPPORTED`, a too-large file throws `TOO_LARGE`, unreadable storage throws `UNREADABLE`, a malformed custom pattern throws `BAD_PATTERN` (capturing `e.description`), no text at all throws `NO_TEXT`, more than `MAX_CHAPTERS` throws `TOO_MANY_CHAPTERS`, and any other problem reports `FAILED`. Pattern errors preserve the failing pattern in `preview.chapterPattern` / `patternError` so the user can correct it without re-picking. Cancellation is dispatched through `cancel()` which, in the `Importing.SHELVING` step, short-circuits the return so the shelving operation finishes instead of leaving the UI stuck in "cancelled" while a book sits halfway on the shelf.

`ImportSettingsRow` exposes the module's on/off switch beside the library's "+" menu item, keeping the feature opt-in and isolated from upstream settings.

**Section sources**
- [ImportScreen.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportScreen.kt#L1-L200)
- [ImportScreen.kt:200-495](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportScreen.kt#L200-L495)

### Chapter boundary algorithm — flow

```mermaid
flowchart TD
    Start(["split(text, custom, markdown)"]) --> Normalize["Normalize CRLF to LF<br/>and split into lines"]
    Normalize --> Scan["Scan lines for headings"]
    Scan --> Kind{"Heading kind?"}
    Kind -->|"Markdown #"<br/>"MD_HEADING"| MdH["Extract heading text"]
    Kind -->|"custom regex"<br/>"matches from start of trimmed line"| Custom["Use trimmed line"]
    Kind -->|"auto heuristic"<br/>"第X章 / Chapter N / Prologue etc."| Auto["Use trimmed line"]
    Kind -->|"none"| NoHead["No heading added"]
    MdH --> Collect["Collect index + heading"]
    Custom --> Collect
    Auto --> Collect
    NoHead --> Collect
    Collect --> HasHeads{"Any headings found?"}
    HasHeads -->|"No"| Single["One chapter covering all lines"]
    HasHeads -->|"Yes"| Preamble["Preamble = lines before first heading"]
    Preamble --> Chapters["Each heading defines a chapter body"]
    Single --> Trim["Trimmed chapter body"]
    Chapters --> Filter["Drop empty-body chapters"]
    Filter --> Chunk{"Length <= maxPartChars?"}
    Chunk -->|"No"| Parts["splitLong by paragraphs"]
    Chunk -->|"Yes"| Keep["Keep as one chapter"]
    Parts --> CheckLimit{"Count > MAX_CHAPTERS?"}
    Keep --> CheckLimit
    CheckLimit -->|"Yes"| TooMany["Throw TOO_MANY_CHAPTERS"]
    CheckLimit -->|"No"| Result(["List<SplitChapter>"])
    Single --> BlankCheck{"Only one chapter with blank title?"}
    BlankCheck -->|"Yes"| Renamed["Renamed to Part 1"]
    BlankCheck -->|"No"| KeepAsIs["Kept as-is"]
    Renamed --> Result
    KeepAsIs --> Result
```

**Diagram sources**
- [ImportChapterSplitter.kt:1-216](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportChapterSplitter.kt#L1-L216)

### Cleaning decision flow

```mermaid
flowchart TD
    Start(["clean(chapters, options)"]) --> Enabled{"options.enabled<br/>and chapters not empty?"}
    Enabled -->|"No"| ReturnOrig(["Return original chapters"])
    Enabled -->|"Yes"| Step1["Pass 1: titleEcho + adsByPattern<br/>per chapter"]
    Step1 --> Step2{"options.adsRepeated<br/>and chapters >= 3?"}
    Step2 -->|"Yes"| Repeat["Find repeated lines >= 12 chars<br/>in >= half of chapters"]
    Step2 -->|"No"| SkipRepeat["Skip statistical pass"]
    Repeat --> DropRepeats["Drop those lines from every chapter"]
    SkipRepeat --> DropEmpty["Drop chapters that became blank"]
    DropRepeats --> DropEmpty
    DropEmpty --> Dups{"options.duplicates?"}
    Dups -->|"Yes"| Dedup["Group by normalized title,<br/>keep first per normalized SHA-256"]
    Dups -->|"No"| KeepDeps["Keep as-is"]
    Dedup --> EmptyCheck{"Result empty?"}
    KeepDeps --> EmptyCheck
    EmptyCheck -->|"Yes"| ReturnOriginal(["Return original chapters, stats empty"])
    EmptyCheck -->|"No"| Stats(["Return cleaned chapters + stats"])
```

**Diagram sources**
- [ImportCleaner.kt:1-306](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportCleaner.kt#L1-L306)

### EPUB construction sequence

```mermaid
flowchart TD
    Start(["build(outputFile, identifier, title, author, language, chapters)"]) --> Require{"chapters not empty?"}
    Require -->|"No"| ThrowReq(["throw IllegalArgumentException"])
    Require -->|"Yes"| Ensure["Ensure parent dir exists"]
    Ensure --> Temp["Create temp file in parent dir"]
    Temp --> Zip["Open ZipOutputStream"]
    Zip --> Mimetype["Write mimetype (STORED)"]
    Mimetype --> Container["Write META-INF/container.xml"]
    Container --> Opf["Write OEBPS/content.opf<br/>manifest + spine + toc=ncx"]
    Opf --> Nav["Write OEBPS/nav.xhtml"]
    Nav --> Ncx["Write OEBPS/toc.ncx"]
    Ncx --> Chaps["Write OEBPS/ch_NNNNN.xhtml per chapter"]
    Chaps --> Atomic["replaceAtomically(temp, outputFile)"]
    Atomic --> Done(["EPUB ready"])
```

**Diagram sources**
- [ImportEpubBuilder.kt:1-222](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportEpubBuilder.kt#L1-L222)

### Cross-reference: Web Novel EPUB building

The `mywebnovel` module maintains its own EPUB builder (`WebNovelEpubBuilder`) with the same structural intent — stable `href`s per chapter index, a fixed `dc:identifier` scheme (`urn:mywebnovel:<sourceId>:<bookPath>`), atomic temp-then-replace writing, and XML-escaping by Unicode code points to preserve emoji and CJK outside the BMP. The crucial architectural distinction, emphasized in both builders' documentation, is that `ImportEpubBuilder` must **not** depend on `mywebnovel`: imports are external files with no source identity, while web-novel EPUBs are derived rows that must keep stable indices across refreshes. Both also share the same design constraints:

- Identifier schemes are stable and caller-supplied (`urn:myimport:...` vs `urn:mywebnovel:...`).
- Chapter hrefs are fixed by 1-based index (`ch_%05d.xhtml`).
- Writing always goes through a temp file and an atomic move so a partial archive is never observable.
- XML escaping is performed by walking Unicode code points so surrogate pairs, emoji, and CJK beyond the BMP survive.
- The importer delegates EPUB generation to the library repository, whereas the web novel downloader rebuilds its own package and then shelves it.

Because both paths ultimately produce standard EPUB 3 archives, imported books and downloaded web novels behave identically once they reach the reader, sharing translation, TTS, and `mytextfix` pipelines.

**Section sources**
- [mywebnovel.md:1-192](file://docs/fork/mywebnovel.md#L1-L192)
- [ImportEpubBuilder.kt:1-222](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportEpubBuilder.kt#L1-L222)

## Dependency Analysis

```mermaid
graph LR
    Screen["ImportScreen"] --> Ctrl["ImportController"]
    Screen --> Prefs["ImportPreferences"]
    Ctrl --> Model["ImportModels"]
    Ctrl --> TextDec["ImportTextDecoder"]
    Ctrl --> DocPar["ImportDocumentParser"]
    Ctrl --> Split["ImportChapterSplitter"]
    Ctrl --> Clean["ImportCleaner"]
    Ctrl --> Epub["ImportEpubBuilder"]
    Ctrl --> Repo["LocalLibraryRepository"]
    DocPar --> Jsoup["org.jsoup.*"]
    Split --> Model
    Clean --> Model
    Epub --> Model
    Prefs --> SharedPrefs["SharedPreferences 'myimport'"]
    Routes["ui/navigation/Routes"] -.-> Screen
    Main["MainActivity"] -.-> Screen
    LibScreen["ui/library/LibraryScreen"] -.-> Screen
```

**Diagram sources**
- [ImportScreen.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportScreen.kt#L1-L200)
- [ImportController.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L1-L50)
- [Routes.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt)
- [MainActivity.kt](file://app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt)
- [LibraryScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/LibraryScreen.kt)

Coupling notes:

- `myimport` depends on **only** `org.jsoup` (for HTML parsing) and the local `LocalLibraryRepository` import hook. There is no network, no database, and no dependency on `mywebnovel`.
- Tight cohesion: `ImportModels` is the sole cross-cutting schema; every stage consumes and returns types from it.
- External integration points: file URI selection (`ActivityResultsContracts.OpenDocument`), `SharedPreferences("myimport")` for feature flags, `ContentResolver` for display name and MIME probing, and the library repo for shelving.

**Section sources**
- [ImportController.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L1-L50)
- [myimport.md:60-120](file://docs/fork/myimport.md#L60-L120)

## Performance Considerations

- **Memory cap**: `ImportTextDecoder.MAX_BYTES = 64 MiB`. Files exceeding this abort during streaming read into a `ByteArrayOutputStream` with a clear error, avoiding holding arbitrarily large buffers. The probe for GB18030 vs Big5 scores only the first 512 KiB.
- **Double-decoding avoidance**: UTF-8 strict decoding fails fast when malformed; GB18030 and Big5 are both near-error-free for arbitrary bytes, so scoring is done on a probe slice rather than the full buffer.
- **Chapter splitting cost**: heading scans are linear in the number of lines. The custom regex path matches only trimmed lines up to 120 characters and requires a start-of-line match, limiting catastrophic backtracking exposure to what the user typed. `splitLong` splits by paragraphs, and oversized paragraphs are sliced at fixed character boundaries so no single chapter body explodes into a multi-megabyte XHTML page that a renderer would have to lay out at once.
- **Duplicate check cost**: `ImportCleaner` hashes each chapter's normalized body (SHA-256) keyed by normalized title, giving expected O(N) behavior for deduplication with a bounded secondary map per title.
- **Statistical cleaning cost**: one pass collects unique normalized lines per chapter capped by length, merging global counts with `HashMap.merge`. Running it below three chapters is skipped entirely.
- **EPUB writing**: `mimetype` is STORED uncompressed by spec requirement; everything else is deflated. Writing goes to a temp file so long builds never corrupt an existing EPUB.
- **Concurrency**: the controller holds exactly one active job; subsequent `preview`/`importNow` calls cancel the previous job via `cancelAndJoin` before launching a new coroutine, and `reclean` likewise replaces any prior background task.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Common failure modes and their causes

| Symptom | Likely cause | Where to look | Resolution |
|---|---|---|---|
| "Unsupported file" error | Extension not in `txt/text/md/markdown/mdown/html/htm/xhtml` and MIME not `*markdown*`/`*html*`/`text/*` | `ImportDocumentParser.formatOf` | Rename the file or convert to a supported format; note the MIME fallback. |
| File too large | Over 64 MiB | `readAll` bounds check against `MAX_BYTES` | Split the source file beforehand; the limit is intentional to bound memory. |
| Unreadable file | Storage permissions failure or provider rejects the stream | `readAll` wrapping | Re-select the file; some providers cannot be read as streams. |
| Empty result / "no text" | File decodes to whitespace only, or every chapter body became blank | `split` throwing `NO_TEXT` | Provide a file with actual content; verify charset override. |
| Bad pattern error | User regex did not compile | `preview` catching `PatternSyntaxException` | Inspect `detail` and correct the expression; the failing pattern remains editable. |
| "Too many chapters" | More than `MAX_CHAPTERS` (10,000) headings/parts | `split` bounds check | Increase the maximum part size so fewer chunks are created, or supply a tighter custom pattern. |
| Book tagged Japanese when it is Chinese | Isolated kana/hangul or punctuation inside CJK text tripped the old rule | `ImportDocumentParser.detectLanguage` | Verified fixed — the new thresholds require kana or hangul to dominate; delete the old EPUB and re-import so `dc:language` is corrected. |
| Mis-detected chapter boundaries | Heuristic patterns do not match the source style | `ImportChapterSplitter.AUTO_HEADINGS` / custom regex | Enter a custom chapter pattern that matches from the start of the trimmed line; see examples below. |
| Valid-looking EPUB still fails opening | Partial archive left on disk after a crash | `replaceAtomically` fallback chain | Delete the orphaned `*.tmp`/`*.epub` and re-import; the write is atomic under normal conditions. |
| Duplicate chapters after import | Duplicate detection off, or chapters differ in normalized text | `ImportCleaner.duplicates` | Enable `clean_duplicates`; verify that chapters really are identical after normalization. |
| Story dialogue removed as ad | Line matched the garbled-font `??` rule | `ImportCleaner.AD_PATTERN` | Disable `adsByPattern` or the `??` rule; the test case proves ordinary prose with `??` is kept when it exceeds the short-garbage thresholds. |
| Cleanup silently skipped | `options.enabled == false` | `clean` early return | Toggle the main cleanup switch on; all sub-options respect it. |
| Cancellation shows "cancelled" while book appears | Cancelling during shelve step | `cancel()` SHELVING guard | This path now lets the short shelving step finish; if it happens, confirm the book exists and close the screen to reset. |

### Concrete usage examples

**Example 1 — Split a long plain-text novel by detected headings.**

A 5 MB UTF-8 Chinese novel file with lines such as `第1章 序言` and `第2章 正文` requires no manual input. The pipeline automatically recognizes `第[数字][章节]` and `Chapter N` patterns, strips the leading `书名：…` / `作者：…` lines so they do not become a chapter, emits a preamble chapter for content before the first heading, and cuts chapters longer than 20,000 characters into labeled parts. On a real sample tested during development (5.27 MB, 489 raw chapters), the cleaner reduced the output to 485 chapters by dropping four exact duplicates and removing hundreds of advertisement lines — while retaining an author event notice that was not a site advertisement.

**Example 2 — Clean Markdown artifacts.**

For a Markdown source, the parser preserves `#` heading lines for the splitter but removes inline markers — image brackets, link brackets, backticks, `**bold**`, `__bold__`, `*em*`, `_em_`, strikethrough, blockquote markers, and list bullets. The resulting EPUB paragraphs are produced from `paragraphsOf(...)`, so hard-wrapped ASCII lines are rejoined with spaces while CJK lines remain glued. Language detection then tags the book correctly rather than guessing from incidental kana.

**Example 3 — Build an EPUB with a table of contents.**

Every generated chapter receives an `OEBPS/ch_NNNNN.xhtml` page, a manifest entry, a spine `itemref` in order, and a nav link in `nav.xhtml` plus an NCX `navPoint`. Titles that were omitted stay blank and render as the chapter index in the table of contents. The package identifier is `urn:myimport:<sha256>` where the digest covers title, author, language, and all chapter titles/bodies — so importing the same material again updates the existing shelf entry instead of duplicating it.

### Best practices for reliable results

- Prefer a source with recognizable heading styles so heuristics apply cleanly.
- Use the custom regex option sparingly; it matches only at the start of a trimmed line and is required to compile before proceeding.
- Leave the default cleanup enabled; it removes repeated title echoes, known ad phrases, statistically repeated lines, duplicate chapters, and previously-empty chapters.
- When encoding is wrong, select the manual charset from the offered list (`UTF-8`, `GB18030`, `Big5`, `UTF-16LE`, `UTF-16BE`) in the preview screen rather than editing the source file.
- After upgrading the language-detection fix, delete any EPUBs imported by older versions and re-import the source so the corrected `dc:language` is written.

**Section sources**
- [ImportController.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt#L1-L120)
- [ImportDocumentParser.kt:1-188](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportDocumentParser.kt#L1-L188)
- [ImportChapterSplitter.kt:1-216](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportChapterSplitter.kt#L1-L216)
- [ImportCleaner.kt:1-306](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportCleaner.kt#L1-L306)
- [myimport.md:120-187](file://docs/fork/myimport.md#L120-L187)

## Conclusion

The `myimport` subsystem delivers a complete, staged pipeline from arbitrary plaintext/markup to a valid EPUB 3 that integrates seamlessly with Liseur's library, reading, translation, speech synthesis, and text-fix systems. Its architecture is deliberately narrow: a single orchestrator (`ImportController`), a handful of pure-processing stages (`ImportTextDecoder`, `ImportDocumentParser`, `ImportChapterSplitter`, `ImportCleaner`, `ImportEpubBuilder`), and a small immutable data surface in `ImportModels`. Constraints are explicit — 64 MiB file ceiling, 10,000 chapter ceiling, automatic-but-heuristic encoding detection, and JSoup-based HTML flattening — and every failure surface maps to a user-visible `ImportError` with actionable detail. The UI gives users precise control over charset, chapter-splitting regex, and cleaning behavior, with robust retry, cancellation, and progress feedback. The module remains fully independent from `mywebnovel`, which maintains its own parallel EPUB builder with its own stability invariants, while both converge on identical EPUB conventions so that sourced and downloaded books read identically once shelved.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### API surface summary

| Entry | Package | Visibility | Purpose |
|---|---|---|---|
| `MyImport.get(context)` | `myimport` | internal object | Process-wide `ImportController` factory |
| `ImportController` | `myimport` | internal class | Preview, reclean, import, retry, cancel, reset |
| `ImportPreferences` | `myimport` | internal class | Feature and cleanup flag persistence |
| `ImportTextDecoder` | `myimport` | internal object | Encoding detection + decode |
| `ImportDocumentParser` | `myimport` | internal object | Format, title, language detection |
| `ImportChapterSplitter` | `myimport` | internal object | Metadata, split, paragraphs |
| `ImportCleaner` | `myimport` | internal object | Rules and statistics |
| `ImportEpubBuilder` | `myimport` | internal object | EPUB assembly |
| `ImportState` variants | `myimport` | internal sealed interface | UI state contract |
| `ImportScreen` | `myimport` | internal composable | File picker, preview, import, error UI |
| `ImportSettingsRow` | `myimport` | internal composable | Settings toggle |

**Section sources**
- [ImportModels.kt:1-66](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportModels.kt#L1-L66)
- [ImportScreen.kt:1-100](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportScreen.kt#L1-L100)

### Integration hooks (external to the module)

The module attaches to the rest of Liseur at four points, all annotated with fork hooks:

- `ui/navigation/Routes.kt` — `Route.MyImport` destination.
- `MainActivity.kt` — `onOpenImport` handler for library and settings navigation branches.
- `ui/library/LibraryScreen.kt` — "+" menu item parameter plus menu entry.
- `ui/settings/SettingsScreen.kt` — parameter plus `ImportSettingsRow`.

String resources are localized across ten `res/values*/strings.xml` bundles with the `myimport_*` prefix. The hook footprint is intentionally confined so the module can be removed cleanly without touching the reader, sync, or core database layers.

**Section sources**
- [myimport.md:60-120](file://docs/fork/myimport.md#L60-L120)
- [ImportScreen.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportScreen.kt#L1-L60)