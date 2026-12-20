# Footnotes & Inline Links

<cite>
**Referenced Files in This Document**
- [FootnoteResolver.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteResolver.kt)
- [FootnoteLayout.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteLayout.kt)
- [FootnoteText.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteText.kt)
- [SameDocumentLinks.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/SameDocumentLinks.kt)
- [NoteVocabulary.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/NoteVocabulary.kt)
- [SourcePeek.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/SourcePeek.kt)
- [ReaderViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt)
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [SelectionHandleFix.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/SelectionHandleFix.kt)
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

This document explains how the reader turns footnote references into readable cards, resolves same-document hyperlinks that Readium ignores, performs dictionary lookups on words tapped inside note definitions, and shows the underlying HTML/markdown snippet while debugging a broken anchor. It is aimed at developers extending footnote behaviour, publishers whose books use non-standard note markup, and anyone diagnosing why a link jumps to the wrong place.

The feature spans three cooperating layers:

- **Identification** — `FootnoteResolver` decides whether an element in the publication's HTML is a note or just somewhere the reader asked to go.
- **Layout** — `FootnoteLayout` injects JavaScript into the book's document to hide notes that belong at the back of the chapter, size glyph-shaped markers, and run the page-repair pass so the card does not paint twice.
- **Rendering** — `FootnoteText` strips back-matter furniture (backlinks, images, `<figure>` blocks) from a note before it enters the Compose text pipeline, keeping only tags `AnnotatedString` can display.

A second pair of components handles in-book navigation that would otherwise be lost silently:

- **`SameDocumentLinks`** installs click capture/listeners so fragment anchors like `<a href="#fn1">` are intercepted and routed through the app's normal link funnel instead of letting the WebView jump with no way back.
- **`NoteVocabulary`** is the single source of truth for "what counts as a note", shared by both the off-main-thread resolver and the live-Web DOM script.

Finally, **`SourcePeek`** models a temporary read of an earlier passage referenced from a character profile: it keeps the saved reading position unchanged until the reader truly reads on, using phase and generation counters rather than wall-clock timing.

## Project Structure

All files live under the reader package, split into a `footnotes` subpackage for the note-rendering family and a sibling file for the peek state model. The table below summarises each file's responsibility.

| File | Responsibility |
| --- | --- |
| `FootnoteResolver.kt` | Locate and sanitise the target fragment identified by an anchor; classify it as a note or a cross-reference. |
| `FootnoteLayout.kt` | Inject per-document JavaScript that hides referenced notes, sizes glyph markers, and guards against hiding whole notes pages. |
| `FootnoteText.kt` | Prepare a note's HTML for the card: drop backlinks, images, and `<svg>/<figure>`, keep only renderable tags, collapse whitespace. |
| `SameDocumentLinks.kt` | Install click listeners in the book document and resolve same-origin, same-path fragment anchors into a safe destination `Link`. |
| `NoteVocabulary.kt` | Canonical lists of EPUB types, ARIA roles, tag names, and reference markers that denote a note. |
| `SourcePeek.kt` | Immutable state machine describing whether the reader is temporarily viewing a source passage versus actually reading there. |
| `ReaderViewModel.kt` | Holds `peek`, `footnote`, and `noteAt`; drives lifecycle transitions between peek phases. |
| `ReaderScreen.kt` | Observes the `peek` flow and calls `SameDocumentLinks.apply(nav)` after the navigator mounts. |

```mermaid
graph TB
    subgraph "Reader UI Layer"
        Screen["ReaderScreen"]
        VM["ReaderViewModel"]
    end

    subgraph "Footnotes Package"
        Resolver["FootnoteResolver"]
        Layout["FootnoteLayout"]
        Text["FootnoteText"]
        Links["SameDocumentLinks"]
        Vocab["NoteVocabulary"]
    end

    subgraph "Reading State"
        Peek["SourcePeek"]
    end

    Screen --> VM
    VM --> Resolver
    VM --> Text
    Screen --> Links
    Links --> Vocab
    Resolver --> Vocab
    Layout --> Vocab
    VM --> Peek
```

**Diagram sources**
- [FootnoteResolver.kt:1-70](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteResolver.kt#L1-L70)
- [FootnoteLayout.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteLayout.kt#L1-L200)
- [FootnoteText.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteText.kt#L1-L85)
- [SameDocumentLinks.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/SameDocumentLinks.kt#L1-L200)
- [NoteVocabulary.kt:1-64](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/NoteVocabulary.kt#L1-L64)
- [SourcePeek.kt:1-49](file://app/src/main/kotlin/com/chmouel/liseur/reader/SourcePeek.kt#L1-L49)
- [ReaderViewModel.kt:680-760](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L680-L760)

## Core Components

### FootnoteResolver

`FootnoteResolver` is the off-main-thread half of the footnote pathway. Its documented contract is narrow and deliberate: given an HTML string and a fragment identifier, return the note's body HTML when the target really is a note, or `null` otherwise.

Key behaviours:

1. **Parse defensively.** The entire parse is wrapped in `runCatching` so malformed or binary publication content never escapes onto the caller's thread. On failure the function returns `null`.
2. **Find the element by id.** `document.getElementById(fragment)` performs the lookup; if there is no such id the function returns `null`. This is why duplicate ids anywhere in the resource produce the *first* match — the first element wins by definition of the API.
3. **Classify via `NoteVocabulary.isNote`.** The element's `epub:type` attribute is read, falling back to a bare `type` attribute because a sanitizer may have flattened the namespace. The role and normalised tag name are passed alongside. Only when classification says "note" does resolution proceed.
4. **Sanitise.** Inner HTML runs through `Jsoup.clean(content, Safelist.relaxed())` before being returned, guaranteeing the card path and the direct-navigation path hand the same shape of content and neither can carry a script into the UI.

The design trade-off captured in the class comment is important: treating a footnote as "go elsewhere" vs. "show a card" must be exactly right. Popping a full chapter on one miss and throwing the reader out of the page for a line of Latin on the other are both worse than the conservative rejection paths already chosen.

**Section sources**
- [FootnoteResolver.kt:1-70](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteResolver.kt#L1-L70)
- [NoteVocabulary.kt:40-64](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/NoteVocabulary.kt#L40-L64)

### NoteVocabulary

`NoteVocabulary` exists because two very different contexts need the same verdict on the same element, and a divergence between them produces a doubled-up or entirely missing note:

- `FootnoteResolver` asks it of a Jsoup document running off the main thread.
- `FootnoteLayout`'s injected JavaScript asks it of the live DOM inside the book's WebView.

The vocabulary consists of four constants plus two predicates:

| Constant / Predicate | Value / Logic |
| --- | --- |
| `NOTE_TYPES` | `{ "footnote", "endnote", "rearnote", "note" }` |
| `NOTE_ROLES` | `{ "doc-footnote", "doc-endnote" }` |
| `NOTE_TAG` | `"aside"` |
| `REF_TYPES` | `{ "noteref" }` |
| `REF_ROLES` | `{ "doc-noteref" }` |
| `isNote(epubType, role, tagName)` | True when any of the three note classifiers matches. Children are never consulted. |
| `isNoteRef(epubType, role)` | True when either reference classifier matches. |

Two details are worth calling out:

- **Namespace prefix handling.** The internal `names` predicate splits the attribute value on `\s+` and compares only the segment after the last colon, so `epub:note` and a plain `note` are treated identically. This mirrors what the injected script's `/\\s+/` regex does, which is why the regex literal is duplicated verbatim.
- **Whitespace flexibility.** Because splitting on `\s+` is used in both places, an author who puts multiple values on separate lines or tabs will match in both the Kotlin and JavaScript sides.

**Section sources**
- [NoteVocabulary.kt:1-64](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/NoteVocabulary.kt#L1-L64)

### SameDocumentLinks

Readium has two doors into the application's link handling, but a plain same-document anchor goes through neither. The footnote pass only selects `a[epub:type=noteref]` with the attribute value spelled exactly that way, and Chromium never calls `shouldOverrideUrlLoading` for a same-document fragment navigation by design. The WebView therefore jumps silently: no card, no way back, Back out of the reader, and the note saved as the reader's place.

`SameDocumentLinks` solves this by asking the document itself, in a listener installed *after* Readium's own, to hand the tap over instead. The listener is registered in **bubble phase** and added last, so a click meets, in order: the capture-phase token mint (below), publisher handlers, Readium's own selection check / decoration hit-test / footnote pass, then the interception. Any click Readium or the publisher consumed sets `defaultPrevented` and is left alone.

Key elements:

- **`SCRIPT`** — A plain-text IIFE with no interpolated variables, deliberately, so the harness in `hack/verify-same-document-links` can lift the exact lines shipped to users and execute them standalone. The script sets `state.installed` on `window.__liseurLinks` to make re-application idempotent.
- **Click capture listener** — Registered with the `true` (capture) flag; calls `LiseurLinks.beginClick()` so the Kotlin side correlates a decoration activation with a later follow call originating from the same dispatch.
- **Click bubble listener** — Skips clicks with `defaultPrevented`, skips selected ranges, walks up via `closest("a")`, skips the exact `epub:type="noteref"` spelling (that is Readium's lane), resolves `href` against `document.baseURI`, compares origin, pathname and search segment against `location.href` (the document's own address, *not* base URI, so a `<base>` pointing elsewhere cannot make another chapter's link appear local), extracts the raw fragment, prevents default, and delegates to `LiseurLinks.follow(fragment)`.
- **`parse(result)`** — Decodes the JSON-encoded string returned by `evaluateJavascript`, stripping surrounding quotes, and maps to `INSTALLED`, `PRESENT` or `FAILED`.
- **`apply(navigator)`** — Calls `navigator.evaluateJavascript(SCRIPT)` inside `try/catch`, swallowing every exception except `CancellationException` (which must propagate). Returns the parsed result.
- **`sameDocumentDestination(resource, fragment)`** — Replaces the fragment on the current resource's URL without resolving or appending a path. Raw and undecoded form is preserved verbatim so a fragment literally containing `%` stays valid.
- **`SameDocumentClicks`** — Per-click correlation using `AtomicInteger` tokens and a `ConcurrentHashMap` of consumed marks. `beginClick()` increments and writes the current token, `markConsumed()` records it, and `currentClickConsumed()` checks whether the decoration listener ate the click. Dispatch order provides the synchronisation: no elapsed-time assumption and no cross-thread visibility question, and two rapid clicks each receive independent tokens.

```mermaid
flowchart TD
    Start(["Click dispatched"]) --> Capture["Capture phase: beginClick()"]
    Capture --> Bubble["Bubble phase listener"]
    Bubble --> Prevented{"defaultPrevented?"}
    Prevented -->|Yes| Ignore["Leave to WebView"]
    Prevented -->|No| Selected{"Selection collapsed?"}
    Selected -->|No| Ignore
    Selected -->|Yes| Anchor{"Closest <a>?"}
    Anchor -->|No| Ignore
    Anchor -->|Yes| IsRef{"epub:type == noteref?"}
    IsRef -->|Yes| Ignore
    IsRef -->|No| Resolve["Resolve href against baseURI"]
    Resolve --> SameOrigin{"Same origin/pathname/search?"}
    SameOrigin -->|No| Ignore
    SameOrigin -->|Yes| Extract["Extract raw fragment"]
    Extract --> HasFrag{"Fragment non-empty?"}
    HasFrag -->|No| Ignore
    HasFrag -->|Yes| Follow["preventDefault + LiseurLinks.follow"]
    Follow --> Result{"Decoration consumed?"}
    Result -->|Yes| NoNav["Skip navigation"]
    Result -->|No| Navigate["Navigate to fragment"]
```

**Diagram sources**
- [SameDocumentLinks.kt:45-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/SameDocumentLinks.kt#L45-L200)

**Section sources**
- [SameDocumentLinks.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/SameDocumentLinks.kt#L1-L200)

### FootnoteLayout

`FootnoteLayout` is responsible for keeping a book's notes out of the page they were written for. EPUB 3 specifies a note should be marked where it belongs and hidden until requested; Readium does no such hiding. Consequently, a book that places its notes in an `<aside>` at the top of the chapter shows the translator's gloss before the sentence being glossed.

The file fixes both problems in the book's own document using the same technique `WideContentFit` uses: Readium links its default stylesheet only when it sees `<style` in the resource, so shipping one ahead of it would cost typography entirely.

Important characteristics:

- **`MOSTLY_NOTES = 0.6`** — How much of a document may be notes before it is treated as a document *of* notes and left alone. Duplicated as a literal inside `SCRIPT`, kept in sync by `FootnoteLayoutTest`.
- **Result enum** — `CHANGED`, `STABLE`, `BLOCKED`, `FAILED`, mirroring `SelectionHandleFix.Result` and `WideContentFit.Result` so callers can fold outcomes consistently.
- **`SCRIPT`** — An IIFE living in a Kotlin `const val` and also lifted verbatim by the harness in `hack/verify-footnotes`. It maintains a `window.__liseurNotes` state object including a per-document random token `n`, plus attributes `data-liseur-note-{tok}`, `data-liseur-mark-{tok}`, and `data-liseur-reflink-{tok}`. Ownership in the *attribute name* (not value) means a publisher's own `data-liseur-note` is never read, never overwritten and never stripped.
- **`typeOf(el)`** — Reads `epub:type` across both XHTML and HTML serialization modes (`getAttributeNS` with the EPUB namespace, `getAttribute("epub:type")`, then plain `type`).
- **`names(value, vocabulary)`** — Splits on `\s+` and compares the part after the last colon, matching both Kotlin's predicate and the script's list.
- **`isNote(el)`** — Matches note type, note role, or `aside` tag.
- **`isRef(el)`** — Matches `noteref` type or `doc-noteref` role.
- **`insideNote(el)`** — Walks ancestors looking for a note parent; used to reject backlinks and intra-note citations.
- **`localFragment(anchor)`** — Resolves `href` against `document.baseURI`. Absolute `#n1` forms and `ch1.xhtml#n1` forms both reduce to the fragment; a mismatch in origin, pathname or search disqualifies it. This covers the classic EPUB2 spelling that Readium's own selector misses.
- **`weight(el)`** — Non-whitespace text length, used to compute how much of the document is meaningful prose versus note furniture.

Safety gates described in the file comment:

1. A note body is hidden only when it is both a note by `NoteVocabulary` *and* pointed at by an anchor in the same document. A chapter of endnotes referenced from the chapters it serves is untouched and stays readable.
2. An anchor that is itself inside a note is a backlink or one note citing another — neither proves the note was referenced from the text.
3. A document that is *mostly* notes is a notes document and nothing past `MOSTLY_NOTES` of its words is hidden at all.

```mermaid
flowchart TD
    Mount["Page mounted"] --> Inject["Inject SCRIPT into document"]
    Inject --> Token["Mint per-document token and attributes"]
    Token --> Scan["Walk anchors referencing targets in this document"]
    Scan --> CheckNote{"Target isNote?"}
    CheckNote -->|No| LeaveAlone["Leave element untouched"]
    CheckNote -->|Yes| Inside{"Inside another note?"}
    Inside -->|Yes| LeaveAlone
    Inside -->|No| Weight{"Prose weight above MOSTLY_NOTES?"}
    Weight -->|No| Hide["Hide note, mark with data-liseur-note"]
    Weight -->|Yes| Size["Size marker, release notes beyond threshold"]
    Size --> Done(["Idle"])
    Hide --> Done
    LeaveAlone --> Done
```

**Diagram sources**
- [FootnoteLayout.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteLayout.kt#L1-L200)

**Section sources**
- [FootnoteLayout.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteLayout.kt#L1-L200)

### FootnoteText

`FootnoteText` prepares a note that was written for the back of the book to be rendered where it was referenced. Two classes of "furniture" must go:

- **Images and figures.** The card is text-only, and a note whose point is a picture is precisely the note that wants opening in full-screen rather than displayed inline.
- **Backlinks.** The little `↩` exists solely to undo a journey the reader is no longer making. In a card it is noise and potentially a trap — it is the one thing that would throw the reader out of the page again.

Implementation details:

- **`forCard(html)`** — Parses defensively, removes `img`, `svg` and `figure` nodes outright, then iterates every anchor. A backlink anchor is removed; any other anchor is unwrapped so quoted cross-reference *text* survives while the target does not. The body HTML is cleaned with a strict whitelist, collapsed, and rejected if collapsing yields blank output.
- **Whitelist `KEEP`** — Starts from `Safelist.none()` and adds only `b, strong, i, em, u, s, sup, sub, p, br, span, small, cite, q, blockquote`. Anything else is dropped here rather than later, which keeps the decision testable without an emulator.
- **`plainText(html)`** — Returns collapsed whitespace-only content for TalkBack and tests.
- **`isBacklink(role, epubType, text)`** — Three recognition paths: `role` containing `doc-backlink`, `epubType` ending in `backlink`, or text consisting purely of arrow characters from `BACKLINK_CHARS` ("↩↰⏎←↑⤴«‹^"). Variation selectors and word joiners (`\uFE0E`, `\uFE0F`, `\u200B`, `\u2060`, `\uFEFF`) are stripped before checking, because real books attach them to arrows.
- **`collapse(text)`** — Normalises non-breaking spaces, collapses runs of whitespace to a single space, coalesces soft line breaks, trims triple-plus newlines down to two, then trims.

```mermaid
flowchart TD
    Input(["HTML note body"]) --> Parse["Jsoup.parse (defensive)"]
    Parse --> RemoveMedia["Remove img, svg, figure"]
    RemoveMedia --> Iterate["Iterate all anchors"]
    Iterate --> Backlink{"Is backlink?"}
    Backlink -->|Yes| Drop["Remove anchor"]
    Backlink -->|No| Unwrap["Unwrap anchor (keep text)"]
    Unwrap --> Clean["Clean with whitelist"]
    Drop --> Clean
    Clean --> Collapse["Collapse whitespace"]
    Collapse --> Empty{"Plain text non-blank?"}
    Empty -->|No| Null["Return null"]
    Empty -->|Yes| Return["Return cleaned HTML"]
```

**Diagram sources**
- [FootnoteText.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteText.kt#L1-L85)

**Section sources**
- [FootnoteText.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteText.kt#L1-L85)

### SourcePeek

`SourcePeek` models a temporary read of an earlier passage referenced from a character profile. Crucially, **looking at a source is not reading there**: while a peek lasts, the shown page is not saved, synced, timed or taken as the furthest place, and the saved place remains `origin`.

State model:

| Field | Default | Meaning |
| --- | --- | --- |
| `origin` | required | Locator where the reader asked from. Never mutated. |
| `phase` | `Phase.PEEKING` | Current stage: peaking or returning. |
| `returning` | `0` | Generation counter incremented per outbound return request. |
| `userTurned` | `false` | Whether the reader has turned a page or scrolled since the source was shown. |

Transitions exposed as immutable copy functions:

- **`endedBy(event, moved)`** — Ends the peek only when `phase == PEEKING && userTurned && moved && event == READER_MOVEMENT`. Arrivals, reflows, chrome coming up, and anything during a Return only show the page; only reader-caused movement ends it.
- **`turned()`** — Sets `userTurned = true` only while `PEEKING`. Ignored during a `RETURNING`.
- **`returningNow()`** — Sets `Phase.RETURNING`, increments `returning`, clears `userTurned`.
- **`returnFailed(generation)`** — When `phase == RETURNING && returning == generation`, resets to `PEEKING` so the peek is recoverable.
- **`returnedBy(generation)`** — True only when `phase == RETURNING && returning == generation`, answering "did this arrival close the round trip?".

The ViewModel wraps this in a `MutableStateFlow<SourcePeek?>` called `peek`, with lifecycle helpers `startPeek()`, `onUserTurn()`, `endPeek()`, `returnFromPeek()` and `returnArrived(generation)`. `startPeek()` reuses the existing instance if present (keeping the first origin when following a source from another source), falls back to `lastLocator`, dismisses any jump-back, suspends sessions for peek semantics, and emits the new state.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Peeking : "startPeek()"
    Peeking --> Returning : "returningNow()"
    Peeking --> Peeking : "turned()"
    Returning --> Peeking : "returnFailed(g)"
    Returning --> Idle : "returnedBy(g) + movement"
    Peeking --> Idle : "endedBy(READER_MOVEMENT)"
    Idle --> Peeking : "startPeek() (no prior)"
```

**Diagram sources**
- [SourcePeek.kt:1-49](file://app/src/main/kotlin/com/chmouel/liseur/reader/SourcePeek.kt#L1-L49)
- [ReaderViewModel.kt:2760-2800](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2760-L2800)

**Section sources**
- [SourcePeek.kt:1-49](file://app/src/main/kotlin/com/chmouel/liseur/reader/SourcePeek.kt#L1-L49)
- [ReaderViewModel.kt:2760-2800](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2760-L2800)

## Architecture Overview

The following diagram shows how the six core files, the ViewModel and the Screen cooperate end to end, from a user tap to rendering.

```mermaid
graph TB
    User(["User taps a note reference"]) --> ReaderScreen["ReaderScreen"]
    ReaderScreen --> ViewModel["ReaderViewModel.noteAt()"]
    ViewModel --> IO["Dispatchers.IO"]
    IO --> Resolver["FootnoteResolver.noteAt(html, fragment)"]
    Resolver --> Vocab["NoteVocabulary.isNote(...)"]
    Vocab --> ResolveOk{"Is note?"}
    ResolveOk -->|No| CrossRef["Treat as cross-reference"]
    ResolveOk -->|Yes| Card["showFootnote(html, link, origin)"]
    Card --> Footer["FootnoteCard composes overlay"]
    ReaderScreen --> SameDoc["SameDocumentLinks.apply(nav)"]
    SameDoc --> Inject["Install click listeners"]
    Inject --> Intercept["Intercept #fragment clicks"]
    ReaderScreen --> Nav["Navigate via sameDocumentDestination()"]
    ViewModel --> PeekModel["SourcePeek lifecycle"]
    PeekModel --> ScreenState["ReaderScreen observes peek flow"]
```

**Diagram sources**
- [FootnoteResolver.kt:1-70](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteResolver.kt#L1-L70)
- [FootnoteLayout.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteLayout.kt#L1-L200)
- [FootnoteText.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteText.kt#L1-L85)
- [SameDocumentLinks.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/SameDocumentLinks.kt#L1-L200)
- [ReaderViewModel.kt:680-760](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L680-L760)
- [ReaderScreen.kt:7419](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L7419)

## Detailed Component Analysis

### Resolution Flow: From a Footnote Reference to Its Target

This sequence traces the complete call chain for tapping a footnote.

```mermaid
sequenceDiagram
    participant U as "User"
    participant S as "ReaderScreen"
    participant VM as "ReaderViewModel"
    participant RES as "FootnoteResolver"
    participant VOC as "NoteVocabulary"
    participant TXT as "FootnoteText"
    participant FD as "Footer Overlay"

    U->>S: Tap footnote marker
    S->>VM: noteAt(link)
    VM->>RES: noteAt(html, fragment)
    RES->>RES: Jsoup.parse(html)
    RES->>RES: getElementById(fragment)
    RES->>VOC: isNote(epubType, role, tagName)
    VOC-->>RES: Boolean
    RES->>RES: Jsoup.clean(content, SAFELIST)
    RES-->>VM: Sanitized HTML or null
    alt Target is a note
        VM->>VM: showFootnote(html, link, origin)
        VM-->>S: footnote StateFlow
        S->>TXT: forCard(html)
        TXT-->>S: Cleaned card text
        S->>FD: Render footnote overlay
    else Target is a cross-reference
        S->>S: Navigate to link directly
    end
```

**Diagram sources**
- [FootnoteResolver.kt:1-70](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteResolver.kt#L1-L70)
- [FootnoteText.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteText.kt#L1-L85)
- [ReaderViewModel.kt:680-760](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L680-L760)

### Vocabulary Sharing Between Kotlin and JavaScript

Because the verdict must not diverge, the vocabulary constants and the split-on-whitespace-plus-prefix-comparison logic exist in two places but stay byte-for-byte consistent via a build-time harness.

```mermaid
classDiagram
    class NoteVocabulary {
        <<object>>
        +Set NOTE_TYPES
        +Set NOTE_ROLES
        +String NOTE_TAG
        +Set REF_TYPES
        +Set REF_ROLES
        +isNote(epubType, role, tagName) boolean
        +isNoteRef(epubType, role) boolean
        -names(attribute, vocabulary) boolean
    }

    class FootnoteResolver {
        <<object>>
        +noteAt(html, fragment) String
        -isNote(element) boolean
    }

    class FootnoteLayout {
        <<object>>
        +String SCRIPT
        +int MOSTLY_NOTES
    }

    class SameDocumentLinks {
        <<object>>
        +String SCRIPT
        +apply(navigator) Result
        +sameDocumentDestination(resource, fragment) Link
    }

    FootnoteResolver --> NoteVocabulary : "uses isNote"
    FootnoteLayout --> NoteVocabulary : "vocabulary literals duplicated"
    SameDocumentLinks --> NoteVocabulary : "vocabulary literals duplicated"
```

**Diagram sources**
- [NoteVocabulary.kt:1-64](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/NoteVocabulary.kt#L1-L64)
- [FootnoteResolver.kt:1-70](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteResolver.kt#L1-L70)
- [FootnoteLayout.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteLayout.kt#L1-L200)
- [SameDocumentLinks.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/SameDocumentLinks.kt#L1-L200)

### Source Peek Lifecycle Through the Reader Chrome

The screen observes `companion.peek` and routes touch events through the peek-aware branch. The relevant wiring:

- `ReaderScreen` collects `companion?.peek?.collectAsStateWithLifecycle()?.value` and passes it into touch handling.
- At navigator mount, `ReaderScreen` calls `SameDocumentLinks.apply(nav)`.
- `ReaderViewModel.startPeek()` either resumes an existing peek instance or creates a new one from `lastLocator`, disabling auto-scroll tracking via `speed.forgetLastPosition()` and `sessions.suspendForPeek()`.
- `endedBy(...)` decides whether a position emission ends the peek. Only `READER_MOVEMENT` with `moved == true` while `userTurned == true` ends the peek.
- `returnFromPeek()` emits the origin plus a fresh generation number; `returnArrived(generation)` closes the round trip only if the generation still matches.

```mermaid
sequenceDiagram
    participant Screen as "ReaderScreen"
    participant VM as "ReaderViewModel"
    participant Model as "SourcePeek"
    participant Nav as "Navigator"

    Screen->>VM: startPeek()
    VM->>Model: copy(phase=PEEKING, userTurned=false)
    Model-->>VM: New SourcePeek(origin)
    VM-->>Screen: peek StateFlow
    Screen->>Nav: Navigate to earlier locator
    Nav->>VM: PositionEvent.READER_MOVEMENT(moved=true)
    VM->>Model: endedBy(event, moved)
    Model-->>VM: true -> endPeek()
    VM->>VM: speed.forgetLastPosition()
    VM->>VM: sessions.resumeAfterPeek()
    VM-->>Screen: peek becomes null
```

**Diagram sources**
- [SourcePeek.kt:1-49](file://app/src/main/kotlin/com/chmouel/liseur/reader/SourcePeek.kt#L1-L49)
- [ReaderViewModel.kt:2760-2800](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2760-L2800)
- [ReaderScreen.kt:3644](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L3644)

## Dependency Analysis

The dependency graph below captures both hard imports and logical ownership relationships.

```mermaid
graph LR
    ReaderScreen["ReaderScreen.kt"] --> ReaderViewModel["ReaderViewModel.kt"]
    ReaderScreen --> SameDocumentLinks["SameDocumentLinks.kt"]
    ReaderViewModel --> FootnoteResolver["FootnoteResolver.kt"]
    ReaderViewModel --> FootnoteText["FootnoteText.kt"]
    ReaderViewModel --> SourcePeek["SourcePeek.kt"]
    FootnoteResolver --> NoteVocabulary["NoteVocabulary.kt"]
    FootnoteLayout["FootnoteLayout.kt"] --> NoteVocabulary
    SameDocumentLinks --> NoteVocabulary
    SelectionHandleFix["SelectionHandleFix.kt"] --> NoteVocabulary
```

**Diagram sources**
- [ReaderScreen.kt:202](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L202)
- [ReaderViewModel.kt:115](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L115)
- [NoteVocabulary.kt:1-64](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/NoteVocabulary.kt#L1-L64)

### Coupling Notes

- **Low coupling on `NoteVocabulary`.** Every component that needs to agree about "what is a note" depends on this one file. There are no cycles involving it.
- **One-way dependencies.** `FootnoteResolver` and `FootnoteLayout` depend on `NoteVocabulary` but not on each other; `FootnoteText` is independent. This makes individual unit testing possible without the others.
- **`SameDocumentLinks` owns its vocabulary literals in `SCRIPT`.** These are duplicated rather than interpolated precisely so the harness can extract and execute them as plain JavaScript. This is a deliberate decoupling at a cost of duplication risk, guarded by `FootnoteLayoutTest`.
- **`ReaderViewModel` is the sole integration hub** for footnotes and peeks; the screen subscribes but the state machine lives here.

**Section sources**
- [NoteVocabulary.kt:1-64](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/NoteVocabulary.kt#L1-L64)
- [SameDocumentLinks.kt:45-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/SameDocumentLinks.kt#L45-L200)
- [ReaderViewModel.kt:680-760](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L680-L760)

## Performance Considerations

Several deliberate choices limit work in hot paths:

- **`withContext(Dispatchers.IO)` on `noteAt`.** Reading the resource and parsing HTML blocks; doing it off the main thread avoids blocking frame rendering for a single footnote query.
- **`runCatching` around both `Jsoup.parse` calls.** Malformed resources return `null` instantly rather than propagating exceptions, keeping the fast path short.
- **`Object.create(null)` for `revealed`.** Avoids inheriting `constructor`/`toString` keys, which are legal ids and could report a note revealed that never was. Cheap but worth stating.
- **Token-per-document attribute names.** Random suffixes mean the injector matches only its own marks, avoiding broad attribute scans.
- **`atomic` token correlation.** `SameDocumentClicks` uses `AtomicInteger` and a `ConcurrentHashMap` keyed by token, giving O(1) mark-and-check with no locks beyond the JVM atomics, and no clock comparisons.
- **`Safelist.none().addTags(...)` whitelist.** Explicit deny-list-by-addition keeps the whitelist minimal and auditable.
- **Idempotent injection.** Both `SameDocumentLinks.apply` and `FootnoteLayout`'s script detect prior installation via `window.__*` state objects, so repeated mounting per page does no redundant work.

## Troubleshooting Guide

### Duplicate IDs cause the wrong target

`FootnoteResolver.noteAt` uses `document.getElementById(fragment)`, which returns the **first** matching element in tree order. If a publication contains two elements sharing the same id, the resolver always reaches whichever appears first. Symptoms include tapping one note and landing on another, or a backmatter note jumping to an early occurrence of the same id.

Mitigations: ensure unique ids in your publication, or guard the id with additional context (for example, restrict the lookup scope to a specific container). Because the lookup happens by id alone, no fallback logic exists within the resolver.

**Section sources**
- [FootnoteResolver.kt:38-65](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteResolver.kt#L38-L65)

### Relative link resolution fails inside EPUB manifests

`SameDocumentLinks` resolves `href` against `document.baseURI` but then compares against `location.href` — the **document's own address**, not the base URI. The file comment explicitly notes this difference: a `<base>` pointing elsewhere must not make another chapter's link look local. Additionally, the comparison requires origin, pathname *and* search segment to all agree.

If a relative anchor inside an EPUB manifest resolves unexpectedly:

- Check the effective `baseURI` produced by the manifest's processing.
- Confirm that the resolved pathname differs enough from the current document's pathname to be rejected as cross-chapter.
- Verify the anchor's `href` is not merely a bare `#id` when it intends to cross a chapter boundary — bare hashes are defined as local.

**Section sources**
- [SameDocumentLinks.kt:45-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/SameDocumentLinks.kt#L45-L200)

### Footnote overlays overlap the keyboard or bottom bar

The overlay is painted over the page by the reader chrome, so a visible keyboard or bottom control bar reduces available vertical space. The layout layer addresses this by:

- Using `MOSTLY_NOTES` to avoid hiding documents that are mostly notes, preventing wholesale loss of content that would force the overlay to cover more area.
- Hiding only notes that are both classified and anchored in the same document, so unrelated `<aside>` pull quotes stay put.
- Sizing glyph markers and releasing notes beyond the threshold rather than clipping arbitrarily.

When the overlay still overlaps input controls, consider reducing the number of simultaneous visible notes and ensuring long notes fall back to full-screen navigation via the `Footnote(…mayFallbackToPublishedPlace)` mechanism rather than staying inline.

**Section sources**
- [FootnoteLayout.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteLayout.kt#L1-L200)
- [ReaderViewModel.kt:680-760](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L680-L760)

### A same-document anchor navigates silently with no way back

This is the behaviour `SameDocumentLinks` exists to correct. If a tap still disappears silently:

- Confirm the note marker is *not* exactly `epub:type="noteref"`, because that spelling is intentionally delegated to Readium.
- Confirm the anchor has an `href` with a non-empty fragment.
- Confirm the resolved origin, pathname and search segment all equal those of `location.href`.
- Confirm no earlier handler set `defaultPrevented` (including Readium's own footnote pass, which prefers its own selector).

If the card renders but shows nothing, verify `FootnoteText.forCard` did not collapse the body to blank text — a note that is only formatting and no prose is rejected deliberately.

**Section sources**
- [SameDocumentLinks.kt:45-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/SameDocumentLinks.kt#L45-L200)
- [FootnoteText.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteText.kt#L1-L85)

### Character profile source is not restored correctly

If `returnFromPeek()`'s destination is missed:

- Verify the generation passed to `returnArrived(generation)` equals the `returning` value emitted by `returningNow()`.
- Check that `endedBy(...)` did not terminate the peek prematurely — it requires `userTurned`, `moved`, and `READER_MOVEMENT` simultaneously.
- Remember that a peek is only recoverable from a failed return while `phase == RETURNING && returning == generation`; once that generation advances or the phase flips, `returnFailed` becomes a no-op.

**Section sources**
- [SourcePeek.kt:1-49](file://app/src/main/kotlin/com/chmouel/liseur/reader/SourcePeek.kt#L1-L49)
- [ReaderViewModel.kt:2760-2800](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2760-L2800)

## Conclusion

The footnote and inline-link subsystem is built around a small set of disciplined boundaries:

- **`NoteVocabulary`** is the single consensus fact about what constitutes a note, shared verbatim between Kotlin and JavaScript.
- **`FootnoteResolver`** performs the off-main-thread lookup and sanitisation, distinguishing notes from cross-references with careful attribute handling and explicit safe-list cleaning.
- **`FootnoteLayout`** fixes Readium's omission of footnote hiding by injecting targeted JavaScript that scopes every mutation to token-owned attributes and applies multiple safety gates before touching an element.
- **`FootnoteText`** narrows note content to tags `AnnotatedString` supports, drops backlinks and media, and normalises whitespace deterministically.
- **`SameDocumentLinks`** restores native fragment navigation that Readium and Chromium ignore, correlating clicks with decorations without relying on timing.
- **`SourcePeek`** expresses the temporary-read semantic as an immutable state machine, ending only on explicit reader movement.

Together these pieces give readers consistent access to notes and same-document links regardless of whether a publication follows standard EPUB 3 conventions strictly, or uses older EPUB 2 markers, ARIA roles, or plain `aside` markup.