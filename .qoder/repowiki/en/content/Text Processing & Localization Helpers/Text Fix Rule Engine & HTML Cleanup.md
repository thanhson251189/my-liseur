# Text Fix Rule Engine & HTML Cleanup

<cite>
**Referenced Files in This Document**
- [TextFixData.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt)
- [TextFixEngine.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt)
- [TextFixHtml.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixHtml.kt)
- [JunkDetect.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/JunkDetect.kt)
- [TextFixContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixContainer.kt)
- [TextFixFeature.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixFeature.kt)
- [TextFixPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixPreferences.kt)
- [TextFixStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixStore.kt)
- [TextFixTransfer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixTransfer.kt)
- [TextFixManagerScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixManagerScreen.kt)
- [TextFixRuleDialog.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixRuleDialog.kt)
- [TextFixEngineTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mytextfix/TextFixEngineTest.kt)
- [TextFixHtmlTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mytextfix/TextFixHtmlTest.kt)
- [TextFixFeatureTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mytextfix/TextFixFeatureTest.kt)
- [2.json](file://app/schemas/com.chmouel.liseur.mytextfix.TextFixDatabase/2.json)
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
9. [Security Considerations](#security-considerations)
10. [Conclusion](#conclusion)

## Introduction

A **Text Fix** in Liseur is a user-authored transformation that runs on the XHTML or HTML content of an EPUB chapter before that content reaches the Readium navigator renderer. Each rule describes what to find and what to write back; when the book's HTML is fetched during reading, Liseur rewrites the text while leaving markup intact, then passes the result into the reader as if it had been produced by the ebook converter.

The subsystem has four responsibilities:

| Responsibility | Primary owner | What it means for the user |
|---|---|---|
| Rule data model | `TextFixRule` in `TextFixData.kt` | Every rule records a search string, replacement, regular-expression toggle, book scope, enabled flag, and persistence metadata. |
| Rule evaluation | `TextFixEngine` | Finds matches at fixed positions, resolves overlaps by longest first, applies ordered precedence between literal and regex rules, and returns either match locations or rewritten output. |
| HTML cleanup | `TextFixHtml` plus `JunkDetect` | Detects junk paragraphs, deduplicates echoes and nested `<p>` tags, decodes entities carefully, applies rules only to text nodes, and preserves comments, CDATA, script, style, and attributes byte-for-byte. |
| Lifecycle wiring | `TextFixFeature`, `TextFixStore`, `TextFixContainer`, preferences and UI | Decides whether to run fixes per book, wraps the EPUB container, optionally rebuilds manifest entries, and provides the manager screen and rule dialog. |

The most important contract is that fixes do not rewrite the stored EPUB bytes. They are recomputed whenever the chapter resource is read through the wrapper created by `wrap`. Bookmarks made before a rule changes can drift, because page position tracking is derived from served bytes rather than from the archived chapter file.

## Project Structure

```mermaid
graph TB
    A["User edits<br/>TextFixRuleDialog"] --> B["TextFixManagerScreen<br/>and Store layer"]
    B --> C["TextFixStore<br/>Room persistence"]
    C --> D["TextFixDatabase<br/>text_fix_rules table"]
    E["Book opens via<br/>TextFixFeature.wrap"] --> F["TextFixEngine.of<br/>per book engine"]
    F --> G["TextFixContainer.get<br/>HTML-only interception"]
    G --> H["fixHtml in<br/>TextFixHtml"]
    H --> I["JunkDetect<br/>signatures and blocks"]
    H --> F
    J["Readium EPUB Container"] --> G
    G --> K["Navigator renderer"]
```

The package is intentionally flat around its domain:

- Data definition, database schema, and DAO live together under `TextFixData.kt`.
- Matching and replacement logic lives in `TextFixEngine.kt`.
- Markup-level cleanup lives in `TextFixHtml.kt` and `JunkDetect.kt`.
- Per-book configuration and container wiring live in `TextFixFeature.kt`.
- Runtime loading and Room access live in `TextFixStore.kt`.
- Persistence format conversion lives in `TextFixTransfer.kt`.
- Preferences and navigation state live in `TextFixPreferences.kt`, `TextFixManagerScreen.kt`, and `TextFixRuleDialog.kt`.
- Test coverage splits behavior into rule matching, HTML rewriting, and feature behavior.

**Section sources**
- [TextFixData.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L1-L75)
- [TextFixEngine.kt:1-414](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L1-L414)
- [TextFixHtml.kt:1-140](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixHtml.kt#L1-L140)
- [JunkDetect.kt:1-272](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/JunkDetect.kt#L1-L272)
- [TextFixContainer.kt:1-65](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixContainer.kt#L1-L65)
- [TextFixFeature.kt:1-179](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixFeature.kt#L1-L179)

## Core Components

### Rule Model: `TextFixRule`

Every persisted record represents one user intention:

| Field | Role | Notes |
|---|---|---|
| `id` | Row identity | Auto-generated Room primary key. |
| `find` | Search value | Plain substring or Java regex depending on the next field. |
| `replace` | Replacement string | Empty replaces the match with nothing; regex groups may appear here. |
| `regex` | Pattern mode flag | Stored as SQLite column `is_regex`; defaults to false. |
| `bookUrl` | Per-book scope | Null means global; non-null scopes the rule to one book. |
| `bookTitle` | Manager label | Not used by the engine, only for naming the managed entry. |
| `enabled` | Activation gate | Disabled rules are filtered out before engine construction. |
| `updatedAt` | Ordering and edit time | Last-write-wins among equal-length matches. |

The design treats `find` as "what the reader saw" and `replace` as "what they should see." Normalization removes zero-width spaces, soft hyphens, BOM characters, non-breaking spaces, em-spaces, ideographic spaces, and applies Unicode NFC before matching. Replacement is normalized without trimming, so intentional leading or trailing spacing survives storage.

The schema version is two. Migration 1 to 2 adds the `is_regex` column with default zero. The database file is named `mytextfix.db` so that upstream Room schema changes never have to know about this fork.

**Section sources**
- [TextFixData.kt:12-43](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L12-L43)
- [TextFixData.kt:45-75](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L45-L75)
- [2.json](file://app/schemas/com.chmouel.liseur.mytextfix.TextFixDatabase/2.json)

### `TextFixEngine`: Rule Evaluation Contract

`TextFixEngine` is constructed per book through `of(rules, bookUrl)`. Its public contract is small but precise:

| Member | Input | Output | Meaning |
|---|---|---|---|
| `empty` | none | `Boolean` | True when no usable literal or regex rule remains. |
| `findMatches(text)` | fragment string | list of start/end/replacement | Non-overlapping matches found left-to-right using half-open indices. |
| `apply(text, formatReplacement)` | fragment string | rewritten string | Returns unchanged input when nothing matched, reducing downstream work. |
| `touches(text)` | fragment string | `Boolean` | Cheap probe so callers avoid full rewriting. |
| `RegexRule` | rule + compiled pattern | internal candidate source | Only created after `runCatching { compileRuleRegex(...) }` succeeds. |

#### Construction and ordering

1. Disabled rules are rejected immediately.
2. Book-scoped rules whose `bookUrl` does not match the current book are rejected.
3. Regex rules are compiled lazily by rule; invalid patterns are dropped from the engine but remain editable in the manager.
4. Empty literal `find` values are rejected.
5. Literal rules where clean `find` equals clean `replace` are skipped.
6. Literal rules are sorted longest-first within their precedence band.
7. Precedence across all usable rules prefers longer matches, then book-scoped over global, then newer `updatedAt`, then larger `id`.
8. Regex rules are independently sorted by book scope, update time, and id.

When no literals and no regexes survive, the constructor returns the shared `EMPTY` instance so every hot path can test `rules.isEmpty()` cheaply.

#### Overlap resolution

If two rules begin at the same position, the engine compares hit length first, then decides whether a book-specific rule wins over a global one, then favors newer updates and finally larger ids. When both a literal substring and a regex match exist at the same position, `bestAt` chooses the better of the two rather than treating them independently. This makes a multi-word replacement protect adjacent single-word matches inside it.

#### Normalization strategy

Fast paths use plain case-insensitive substring comparison. Slow normalization builds a mapped view that skips zero-width noise, collapses combining marks into grapheme clusters, converts specific whitespace categories to normal space, and converts to NFC. Matches in that view are remapped back into original byte or character spans. Because HTML text nodes may contain XML entities, `TextFixHtml` also maps decoded entity output back to original raw-text positions before applying replacements.

```mermaid
flowchart TD
    Start(["Engine.apply(text)"]) --> Empty{"empty<br/>or text empty?"}
    Empty -->|Yes| ReturnOriginal["Return original text"]
    Empty -->|No| Fast{"regexRules<br/>empty and<br/>no normalization needed?"}
    Fast -->|Yes| LiteralLoop["Left-to-right<br/>region match loop"]
    LiteralLoop --> ChangedLiteral{"Any match?"}
    ChangedLiteral -->|Yes| BuildOutputLiteral["Append unmatched<br/>then replace text"]
    ChangedLiteral -->|No| ReturnLiteralOriginal["Return original text"]
    Fast -->|No| SlowBuild["Normalize with offsets,<br/>build regex candidates"]
    SlowBuild --> GeneralLoop["Left-to-right scan<br/>with bestAt selection"]
    GeneralLoop --> ChangeDecision{"Hit found?"}
    ChangeDecision -->|No| CopyRaw["Copy raw segment"]
    ChangeDecision -->|Yes| EmitReplace["Emit formatted replacement,<br/>advance cursor"]
    CopyRaw --> GeneralLoop
    EmitReplace --> GeneralLoop
    GeneralLoop --> AnyChanged{"Modified anything?"}
    AnyChanged -->|No| ReturnSlowOriginal["Return original text"]
    AnyChanged -->|Yes| ReturnResult["Return rebuilt string"]
    ReturnLiteralOriginal --> End(["Exit"])
    BuildOutputLiteral --> End
    ReturnOriginal --> End
    ReturnSlowOriginal --> End
    ReturnResult --> End
```

**Diagram sources**
- [TextFixEngine.kt:131-255](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L131-L255)
- [TextFixEngine.kt:257-303](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L257-L303)
- [TextFixEngine.kt:305-365](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L305-L365)

#### Regex replacement expansion

The built-in replacement formatter supports `$1`, `${name}`, and `\$`. Unknown named groups expand to nothing instead of throwing. Digit groups follow Java-like longest-digit scanning, so an ambiguous sequence such as `$12` with only one group becomes `$1` followed by literal `2`. A catastrophic backtracking pattern cannot escape the budget applied per rule; the matcher is stopped after `MAX_REGEX_MATCHES_PER_RULE` and candidates are limited to `MAX_REGEX_CANDIDATES`.

**Section sources**
- [TextFixEngine.kt:305-365](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L305-L365)
- [TextFixEngine.kt:366-414](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L366-L414)
- [TextFixEngineTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mytextfix/TextFixEngineTest.kt)

### `TextFixHtml` and `JunkDetect`

`fixHtml(html, engine, junk, stripRepeats)` is the bridge between a whole chapter file and the per-node word engine. Its pipeline is deliberately ordered:

1. Skip everything when the engine is empty, there is no junk set, and repeat stripping is disabled.
2. Repair nested `<p>` pairs when repeat stripping is requested.
3. Strip whole paragraph blocks whose normalized content appears in the junk set.
4. Drop repeated title echoes and adjacent duplicate blocks when repeat stripping is requested.
5. If no word rules remain and no more junk work exists, return the cleaned markup without scanning every tag.
6. Walk the remaining markup and treat these segments differently:
   - Unmatched `<` tokens up to the next `<` become plain text and may be rewritten.
   - Comments pass through unexamined.
   - CDATA sections pass through unexamined.
   - Opening tags including their quoted attributes pass through completely.
   - `script` and `style` bodies are tracked so their content copies verbatim until the corresponding closing tag.
   - Junk signatures detected outside a `<p>` context suppress only the offending text node, not surrounding markup.

Entity handling matters for safety and correctness. `TextFixHtml` decodes named and numeric entities into code points only for text nodes that need normalization or rule application, maps those decoded positions back into raw XML positions, and then escapes back to `&amp;`, `&lt;`, and `&gt;` in replacements. Unknown entities are preserved verbatim instead of being interpreted. `JunkDetect.decodeSingleEntity` rejects surrogate code points and accepts only ranges outside `0xD800..0xDFFF`.

#### Heuristic constants

| Constant | Purpose |
|---|---|
| `MIN_SIGNATURE_CHARS = 12` | Shorter normalized blocks cannot be junk signatures. |
| `MIN_SIGNATURE_FILES = 3` | A paragraph must appear in at least three sampled chapters. |
| `MIN_SIGNATURE_RATIO = 0.5` | The fraction of samples required for a signature. |
| `MIN_REPEAT_CHARS = 8` | Adjacent duplicates shorter than this are not removed. |
| `MAX_TITLE_ECHO_BLOCKS = 4` | Only early repeated title-like blocks are suppressed. |
| `MAX_SAMPLE_FILES = 16` | Chapters sampled for junk signatures. |
| `MAX_DUP_GROUP = 150` | Maximum distinct links considered per repeated name group. |

#### Paragraph duplication logic

`duplicateChapters` groups chapter links by normalized lowercased title. For each group with multiple members, it keeps the digest of the first readable chapter and classifies later chapters as copies when their digest repeats the kept value. When the first chapter's digest could not be read, it uses an unread sentinel rather than incorrectly marking later chapters as copies. Continuations receive their own digest slot so a scraper-split chapter is not treated as a second copy.

```mermaid
flowchart TD
    ChapterList["Chapter links grouped<br/>by normalized title"] --> Many{"More than one<br/>in group?"}
    Many -->|No| Ignore["Keep original link order"]
    Many -->|Yes| First["Digest first readable chapter"]
    First --> Later["Inspect remaining chapters"]
    Later --> Readable{"Digest readable<br/>and non-empty?"}
    Readable -->|No| KeepLink["Keep link but do not<br/>claim further copies"]
    Readable -->|Yes| SameAsKept{"Digest already kept?"}
    SameAsKept -->|Yes| MarkCopy["Mark as exact copy"]
    SameAsKept -->|No| AddContinuation["Mark continuation and<br/>add digest to kept set"]
    MarkCopy --> End(["Hidden keys include<br/>copies and continuations"])
    AddContinuation --> End
    KeepLink --> End
    Ignore --> End
```

**Diagram sources**
- [JunkDetect.kt:237-272](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/JunkDetect.kt#L237-L272)
- [TextFixFeature.kt:68-124](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixFeature.kt#L68-L124)

**Section sources**
- [TextFixHtml.kt:1-140](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixHtml.kt#L1-L140)
- [JunkDetect.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/JunkDetect.kt#L1-L200)
- [JunkDetect.kt:201-272](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/JunkDetect.kt#L201-L272)
- [TextFixHtmlTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mytextfix/TextFixHtmlTest.kt)

### `TextFixContainer` and Encoding

`TextFixContainer` delegates every non-HTML URL straight to the underlying EPUB container. The HTML decision is based on the decoded path segment without query or fragment, accepting `.xhtml`, `.html`, and `.htm`. It then decodes the bytes, calls `fixHtml`, and converts the resulting string back to bytes using the detected charset.

Charset detection prioritizes UTF-8, UTF-16BE, and UTF-16LE byte order marks. Otherwise it scans up to 2048 bytes for an XML `encoding=` attribute or a meta `<meta charset=...>` declaration and falls back to UTF-8 if none parses. Unknown declarations throw during `Charset.forName` and are caught by `runCatching` inside the feature layer where available; the direct container helper returns whatever the declared value resolves to or otherwise relies on UTF-8 semantics from the calling decode function.

**Section sources**
- [TextFixContainer.kt:1-65](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixContainer.kt#L1-L65)

## Architecture Overview

```mermaid
sequenceDiagram
    participant Reader as "Readium Navigator"
    participant Container as "TextFixContainer"
    participant Base as "EPUB Container"
    participant Engine as "TextFixEngine"
    participant Html as "fixHtml"
    participant Junk as "JunkDetect"

    Reader->>Container: get(Chapter.xhtml)
    Container->>Container: isHtml(url)
    alt Not HTML
        Container-->>Reader: delegate Resource unchanged
    else HTML
        Container->>Base: get(url)
        Base-->>Container: chapter bytes
        Container->>Container: decodeHtmlBytes
        Container->>Engine: touches / apply
        Engine-->>Container: matches or rewritten text
        Container->>Html: fixHtml(chapter, engine, junk, stripRepeats)
        Html->>Junk: repairParagraphs or stripBlocks
        Junk-->>Html: cleaned paragraphs
        Html-->>Container: chapter string
        Container->>Container: encode to detected charset
        Container-->>Reader: Resource bytes
    end
```

**Diagram sources**
- [TextFixContainer.kt:16-34](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixContainer.kt#L16-L34)
- [TextFixFeature.kt:29-50](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixFeature.kt#L29-L50)
- [TextFixHtml.kt:14-78](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixHtml.kt#L14-L78)

### Reading session lifecycle

`TextFixFeature.wrap(container, manifest, job, bookUrl)` is invoked once per opened publication. It performs these decisions:

1. Load stored rules eagerly if necessary.
2. Read preference flags for fixing reading and cleaning junk.
3. If both are disabled, return the original container without modification.
4. Build a per-book engine only when rule-based fixing is enabled.
5. Sample paragraph signatures only when junk cleaning is enabled.
6. If neither engine nor junk nor repeat stripping is active, return the original container.
7. Otherwise wrap the container with `TextFixContainer`.

Manifest cleanup is a separate step. `cleanManifest` walks sibling links sharing the same normalized title, computes lightweight chapter digests from the first head bytes plus file size, and then hides or optionally skips duplicate chapters. Repeated content names are handled differently for identical copies versus split continuations, so words from the latter still survive even when their contents entries are hidden.

## Detailed Component Analysis

### `TextFixStore` and Preference Wiring

`TextFixStore` owns the Room-backed access path: observe the live rule list, fetch all rules, insert or update one or many, enable or disable by id and timestamp, delete one rule, and remove all rules for one `bookUrl`. It exposes `engineFor(bookUrl)` so `TextFixFeature` receives an engine containing exactly that book's enabled rules plus applicable global ones.

Persistence normalization happens in several places. Rules are accepted from the manager, written back through the store, normalized before comparison with existing records, and emitted again by `TextFixTransfer`. The round-trip guarantees preserve regex syntax for regex rules while collapsing ordinary find strings into canonical whitespace and NFC form.

Preference wiring reads `fixReading` and `cleanJunk` from `TextFixPreferences`, which is the single switch controlling both engine construction and manifest/junk behavior.

**Section sources**
- [TextFixStore.kt:100-125](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixStore.kt#L100-L125)
- [TextFixStore.kt:150-160](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixStore.kt#L150-L160)
- [TextFixFeature.kt:33-50](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixFeature.kt#L33-L50)

### Import and Export Through `TextFixTransfer`

Import and export translate between the persisted rule model and a shareable transfer shape. Export normalizes `find` and `replace` consistently with how `TextFixStore` persists them. Import lowercases the normalized find when searching for existing records, preserving the editor-facing casing while keeping lookup stable. Regex rules preserve their escaped dollar syntax during this translation.

**Section sources**
- [TextFixTransfer.kt:105-125](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixTransfer.kt#L105-L125)
- [TextFixTransfer.kt:140-155](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixTransfer.kt#L140-L155)

### User Interface: `TextFixManagerScreen` and `TextFixRuleDialog`

`TextFixManagerScreen` is the surface for listing, creating, editing, enabling, deleting, importing, and exporting rules. It composes:

- Live rule observation from the store.
- Dialog navigation for adding or editing a rule.
- Export through the transfer helper.
- Import through file selection backed by the same transfer helper.
- Toggle visibility through enabled state.

`TextFixRuleDialog` renders a `find` field, a `replace` field, a boolean `regex` toggle, optional book scoping, and save/cancel actions. It pre-normalizes initial input, recalculates a cleaned `find` when saving based on the selected mode, and submits a complete `TextFixRule` to the store so persistence and future engine construction share one normalization point.

```mermaid
sequenceDiagram
    participant User as "Reader"
    participant Screen as "TextFixManagerScreen"
    participant Dialog as "TextFixRuleDialog"
    participant Store as "TextFixStore"
    participant DB as "Room Database"
    participant Feature as "TextFixFeature"
    participant Engine as "TextFixEngine"

    User->>Screen: open Text Fix screen
    Screen->>Store: observe()
    Store->>DB: SELECT ORDER BY updated_at DESC, id DESC
    DB-->>Store: rule rows
    Store-->>Screen: Flow of lists
    User->>Dialog: create or edit rule
    Dialog->>Dialog: normalize inputs
    Dialog->>Store: upsert(rule)
    Store->>DB: persist updated timestamp
    Note over Store,Engine: Future engines build from new rules
    User->>Feature: open book
    Feature->>Engine: of(rules, bookUrl)
    Engine-->>Feature: ready engine
    Feature->>Screen: changed reading output
```

**Diagram sources**
- [TextFixManagerScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixManagerScreen.kt)
- [TextFixRuleDialog.kt:58-72](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixRuleDialog.kt#L58-L72)
- [TextFixStore.kt:48-75](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixStore.kt#L48-L75)
- [TextFixEngine.kt:305-365](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L305-L365)

**Section sources**
- [TextFixRuleDialog.kt:58-72](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixRuleDialog.kt#L58-L72)

## Dependency Analysis

```mermaid
classDiagram
    class TextFixRule {
        +Long id
        +String find
        +String replace
        +Boolean regex
        +String bookUrl
        +String bookTitle
        +Boolean enabled
        +Long updatedAt
    }

    class TextFixEngine {
        +Boolean empty
        +List~TextFixMatch~ findMatches(text)
        +String apply(text, formatReplacement)
        +Boolean touches(text)
        +static of(rules, bookUrl)
    }

    class TextFixMatch {
        +Int start
        +Int end
        +String replace
    }

    class TextFixHtmlKt {
        +String fixHtml(html, engine, junk, stripRepeats)
    }

    class JunkDetect {
        +Set~String~ signatures(samples)
        +String stripBlocks(html, junk)
        +String repairParagraphs(html)
        +String stripRepeats(html)
        +String decodeEntities(text)
        +String digest(text)
    }

    class TextFixContainer {
        +Set~Url~ entries
        +Resource get(url)
    }

    class TextFixFeature {
        +Container~Resource~ wrap(container, manifest, job, bookUrl)
        +Manifest cleanManifest(manifest, container, job)
    }

    class TextFixDatabase {
        +TextFixRuleDao rules()
    }

    class TextFixRuleDao {
        +Flow~List~TextFixRule~~ observe()
        +List~TextFixRule~ all()
        +Long upsert(rule)
        +void upsertAll(rules)
        +void setEnabled(id, enabled, at)
        +void delete(id)
        +void deleteBook(bookUrl)
    }

    TextFixEngine --> TextFixMatch : creates
    TextFixEngine --> TextFixRule : consumes
    TextFixHtmlKt --> TextFixEngine : invokes
    TextFixHtmlKt --> JunkDetect : normalizes and strips
    TextFixContainer --> TextFixHtmlKt : calls fixHtml
    TextFixContainer --> TextFixEngine : passes engine
    TextFixFeature --> TextFixContainer : builds
    TextFixFeature --> TextFixEngine : constructs via store
    TextFixFeature --> JunkDetect : samples signatures
    TextFixContainer ..|> Container
    TextFixDatabase --> TextFixRuleDao : exposes
```

**Diagram sources**
- [TextFixData.kt:20-75](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L20-L75)
- [TextFixEngine.kt:120-365](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L120-L365)
- [TextFixHtml.kt:14-78](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixHtml.kt#L14-L78)
- [JunkDetect.kt:13-151](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/JunkDetect.kt#L13-L151)
- [TextFixContainer.kt:11-34](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixContainer.kt#L11-L34)
- [TextFixFeature.kt:29-124](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixFeature.kt#L29-L124)

### Coupling notes

- `TextFixEngine` depends only on Kotlin standard libraries and rule records. This keeps it JVM-testable and independent of Android APIs.
- `TextFixHtml` depends on `TextFixEngine` and `JunkDetect` but never directly touches Room or Android.
- `TextFixContainer` depends on `TextFixHtml` and encoding helpers. It implements the shared EPUB container interface to plug into `org.readium.r2.shared.util.data.Container`.
- `TextFixFeature` depends on everything except UI. It performs high-level orchestration and produces manifests or containers suitable for the navigator.
- UI components depend on store and transfer helpers rather than accessing Room tables directly.

## Performance Considerations

| Area | Optimization | Rationale |
|---|---|---|
| Empty check | `TextFixEngine.empty` short-circuits `apply` and `findMatches` | Avoids allocation on books with no effective rules. |
| Literal fast path | `regionMatches` loop when no regex is present and normalization is unnecessary | Eliminates heavy NFC and grapheme mapping for common text. |
| Normalization gating | `needsSlowNormalization` checks characters before building mappings | NFC and cluster map are expensive only when special whitespace or combining marks are present. |
| Position mapping | Offset arrays map normalized back to original spans | Prevents repeated decoding and protects untouched entity segments. |
| Regex budget | 20,000 matches per rule and 50,000 total candidate slots | Protects heap on large files with pathological input. |
| Duplicate suppression | Digests skip `<head>` and inner tags | Comparison stays near the readable front matter instead of scanning entire chapters. |
| Signature sampling | Up to 16 chapters spread across the book | Keeps junk detection bounded regardless of very long TOCs. |
| Entity decode-on-demand | `decodeEntitiesMapped` iterates once and yields raw segments without decoding unknown entities | Reduces memory churn while allowing XML-aware replacement later. |

Because `apply` returns the original reference when nothing matched, readers can call it repeatedly on translation fragments without paying full rewrite cost after the first pass.

## Troubleshooting Guide

| Symptom | Likely cause | Where to inspect |
|---|---|---|
| Rule appears saved but does not run | `find` and normalized `replace` became equal and were skipped by `TextFixEngine.of`. | `TextFixEngine.of` filtering branch. |
| Regex rule is silent | Compilation failed and was excluded from the engine. | `TextFixEngine.of` regex branch. |
| Replacement contains raw `<` or `&` | Replacements go through `escapeXmlText` and should not expose markup unless intentionally designed. | `TextFixHtml.escapeXmlText`. |
| Book-specific rule does not activate | `bookUrl` differs from the currently opened book. | `TextFixEngine.of` book-scope filtering. |
| Junk removal affects unexpected text | The signature is too broad or repeat stripping detected a title echo above the threshold. | `JunkDetect.signatures`, `stripRepeats`. |
| Page numbers drift after editing rules | Page positions derive from served bytes, not from archived chapter bytes. | `TextFixHtml` comment explaining rewritten serving behavior. |
| Imported rule differs from the exported one | `find` is lowercased only when imported to locate existing records; casing is preserved in storage. | `TextFixTransfer.import` lowercasing branch. |
| Rule fails to persist | Validation failed or Room insert/update threw; timestamps control `observe()` ordering. | `TextFixStore.upsert`, DAO queries ordered by `updated_at DESC, id DESC`. |

Tests confirm engine overlap behavior, HTML rewriting boundaries, and feature behavior such as sample-junk filtering and manifest cleaning.

**Section sources**
- [TextFixEngine.kt:305-365](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L305-L365)
- [TextFixEngine.kt:366-414](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L366-L414)
- [TextFixHtml.kt:14-20](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixHtml.kt#L14-L20)
- [TextFixTransfer.kt:140-155](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixTransfer.kt#L140-L155)
- [TextFixData.kt:50-60](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L50-L60)
- [TextFixEngineTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mytextfix/TextFixEngineTest.kt)
- [TextFixHtmlTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mytextfix/TextFixHtmlTest.kt)
- [TextFixFeatureTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mytextfix/TextFixFeatureTest.kt)

## Security Considerations

Text fixes operate on two forms of input that should be treated as untrusted:

1. User-written rules that may contain arbitrary Java regular expressions.
2. EPUB chapter HTML scraped or downloaded from third-party sources.

### Rule risks

A malicious or poorly written regex can:

- Backtrack catastrophically on pathological input.
- Allocate large replacement strings through captured groups.
- Match excessively and exhaust budgets across a chapter.

The engine defends against most runaway behavior by limiting matches per rule and overall candidate slots. However, it does not enforce execution time limits, CPU quotas, or a sandboxed matcher API. Long-running chapters can still hold the thread while matching.

Recommended mitigations:

- Do not allow bulk import of regex rules without validation or explicit confirmation.
- Warn users when a regex matches thousands of times.
- Treat newly imported rules cautiously; prefer non-regex substring rules where possible.
- Validate that replacements contain no exploit vectors before they reach `escapeXmlText`.
- Record and monitor unusual `updatedAt` churn that could indicate rule spam.

### Markup risks

EPUB HTML may contain:

- Script or style elements.
- Arbitrary attributes, including malformed or oversized attribute values.
- Entities encoding any code point, including surrogate ranges.
- Nested paragraphs and broken tags.

`TextFixHtml` does not interpret JavaScript. Tag names, attributes, comments, CDATA, script, and style bodies pass through literally. Script and style content is detected by scanning for the opening tag and copying bytes until the matching close tag is found; if no close tag is found, the remainder of the file is copied unchanged rather than triggering an exception. This is deliberate robustness: a truncated EPUB must not crash the reader, even though it leaves malformed script content in place.

Entity handling guards against undefined or unsafe code points. `decodeSingleEntity` explicitly refuses surrogate halves, while numeric hex and decimal forms are converted only when their value lies within valid Unicode ranges. Unknown entities stay as raw entity text so they cannot silently change meaning.

The most serious interaction is that replacements can introduce characters normally illegal inside HTML text: `<`, `>`, and `&` are escaped by `escapeXmlText`. Still, application logic must ensure replacements do not produce nested quotes, broken attribute boundaries, or injected scripts through legitimate-looking text. Prefer conservative replacement strings and validate user-provided rules before saving.

### Summary policy

| Input | Threat | Defense | Remaining caution |
|---|---|---|---|
| Regex rule | CPU exhaustion or heap pressure | Per-rule match cap, total candidate budget, runtime-safe compilation | No timeout or process isolation |
| EPUB HTML | Broken parser, hostile markup | Verbatim non-text segments, entity range guards, error-tolerant tag scan | Malformed files keep copying to end when close tags are missing |
| Imported rule | Silent misconfiguration | Lowercased lookup match, normalization of stored find | Existing display casing is preserved |

Cross-reference the Translation section for tokenization concerns, since `TextFixEngine` deliberately avoids complex tokenizer state and operates on flattened text. Cross-reference the Reading Experience section for the moment fixed content enters the navigator: through `TextFixContainer.get`, after `fixHtml`, before Readium renders page fragments.

## Conclusion

The `mytextfix` subsystem separates three cleanly defined jobs: persistent rule definitions, deterministic rule evaluation, and safe HTML-level cleanup. `TextFixRule` captures user intent without leaking implementation details. `TextFixEngine` defines a predictable contract: identify matches by length, book scope, recency, and id, and return either positions or fully rewritten text. `TextFixHtml` confines dangerous rewriting to textual content, preserves markup and script boundaries, and repairs known scrapers' `<p>` soup before pattern matching begins. `JunkDetect` adds lightweight heuristics that reduce repetitive ads, TOC echoes, and duplicate chapters without requiring server-side cooperation.

For maintainers, the strongest architectural choices are pure-function matching, separation of DOM-like scanning from plain-text algorithms, and deferred per-book engine construction. For operators, the strongest operational rules are to constrain regex volume, accept that bookmarks can drift after edits, and treat imported rules as potentially hostile until validated. Together these make text fixes safer, cheaper, and easier to reason about than generic post-render scripting.