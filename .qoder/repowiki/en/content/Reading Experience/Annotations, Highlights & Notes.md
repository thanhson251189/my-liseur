# Annotations, Highlights & Notes

<cite>
**Referenced Files in This Document**
- [Annotations.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/Annotations.kt)
- [BookAnnotation.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt)
- [HighlightPalette.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/HighlightPalette.kt)
- [NoteEditor.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteEditor.kt)
- [NoteMarkdown.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteMarkdown.kt)
- [NoteRendering.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteRendering.kt)
- [NoteSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteSheet.kt)
- [BookmarkRibbon.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/BookmarkRibbon.kt)
- [SmartTextActions.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SmartTextActions.kt)
- [SelectionToolbarSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/SelectionToolbarSheet.kt)
- [TextIntents.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/TextIntents.kt)
- [ADR 0026](file://docs/adr/0026-a-configurable-highlight-palette.md)
- [ADR 0027](file://docs/adr/0027-a-tapped-note-opens-as-a-note.md)
- [ADR 0047](file://docs/adr/0047-the-selection-bar-keeps-one-colour-and-a-more.md)
- [ADR 0049](file://docs/adr/0049-selection-actions-stay-in-main-row.md)
- [ADR 0068](file://docs/adr/0068-notes-are-written-full-screen-in-light-markdown.md)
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
This document explains how Liseur's reader turns a text selection into an annotation, how highlights and notes are stored, rendered, edited, synced and exported, and how bookmarks and smart actions fit into the same pipeline. It covers the data model (`BookAnnotation`), the decoration layer that paints highlights back onto pages, the highlight palette system that controls which colours appear on the selection bar, the Markdown-based note editor, the note preview sheet, bookmark ribbons, smart classification actions, the selection toolbar sheet, and Android text intents used for sharing, lookup and external handling.

It also documents known constraints documented by design decisions: anchors shift after EPUB repagination; only one colour is offered in the selection bar by default (a single colour rule); selection actions live in the main row so nothing is hidden behind a dropdown; and tapping a note opens the dedicated note screen instead of the action row.

## Project Structure
The annotation subsystem sits under two packages:

- `com.chmouel.liseur.reader.annotations` — the UI-facing logic: tint enum, decoration conversion, palette, note editor, markdown parser/renderer, note sheet, bookmarks, smart classification, and text intents.
- `com.chmouel.liseur.data.db` — persistence via Room: `BookAnnotation` entity, the `LibraryNote` projection, and the `BookAnnotationDao`.

```mermaid
graph TB
    subgraph "Reader annotations"
        AT["Annotations.kt<br/>toDecorations, locator"]
        HP["HighlightPalette.kt<br/>offered / default / shown"]
        NE["NoteEditor.kt<br/>full-screen Markdown editor"]
        NM["NoteMarkdown.kt<br/>parser + editor styles"]
        NR["NoteRendering.kt<br/>noteAnnotated, VisualTransformation"]
        NS["NoteSheet.kt<br/>read-only note view"]
        BR["BookmarkRibbon.kt<br/>corner ribbon"]
        STA["SmartTextActions.kt<br/>classification actions"]
        TI["TextIntents.kt<br/>share / lookup / AI prompt"]
    end

    subgraph "Data persistence"
        BA["BookAnnotation.kt<br/>entity + DAO"]
    end

    subgraph "Reader chrome"
        STS["SelectionToolbarSheet.kt<br/>bottom-sheet editor"]
    end

    AT --> BA
    NR --> NM
    NE --> NM
    NS --> NR
    STS --> HP
    STA --> TI
```

**Diagram sources**
- [Annotations.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/Annotations.kt#L1-L85)
- [BookAnnotation.kt:1-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L1-L184)
- [HighlightPalette.kt:1-101](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/HighlightPalette.kt#L1-L101)
- [NoteEditor.kt:1-386](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteEditor.kt#L1-L386)
- [NoteMarkdown.kt:1-314](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteMarkdown.kt#L1-L314)
- [NoteRendering.kt:1-45](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteRendering.kt#L1-L45)
- [NoteSheet.kt:1-232](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteSheet.kt#L1-L232)
- [BookmarkRibbon.kt:1-156](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/BookmarkRibbon.kt#L1-L156)
- [SmartTextActions.kt:1-181](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SmartTextActions.kt#L1-L181)
- [SelectionToolbarSheet.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/SelectionToolbarSheet.kt#L1-L39)
- [TextIntents.kt:1-140](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/TextIntents.kt#L1-L140)

**Section sources**
- [Annotations.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/Annotations.kt#L1-L85)
- [BookAnnotation.kt:1-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L1-L184)

## Core Components

### Data model: BookAnnotation and AnnotationKind
The persistent unit is `BookAnnotation`, keyed by a stable identifier rather than the book file path, so marks survive a calibre-web download being removed and re-fetched. Fields include the passage text, the free-form note, the highlight tint name, chapter title, page position, total progression, and timestamps (`created_at`, `note_created_at`, `note_updated_at`, `updated_at`). The `AnnotationKind` enum distinguishes HIGHLIGHT, NOTE, BOOK_NOTE and BOOKMARK.

Key behaviors in the DAO:

| Operation | Purpose | Behaviour |
|---|---|---|
| `observe(bookId)` | Stream annotations for one book | Ordered by `total_progression`, then `created_at` |
| `observeLibraryNotes()` | Notebook list across all annotated books | Joins against `books` to get title/author; excludes bookmarks |
| `count` / `observeMarkCount` | Bookmarks excluded from counts | Only HIGHLIGHT, NOTE, BOOK_NOTE |
| `all` / `firstBackupPage` / `nextBackupPage` | Backup export | Paged by `(book_id, id)` |
| `byId(id)` | Single lookup | Used by sync and edit |
| `upsert` / `insertMissing` | Create or ignore duplicates | `OnConflictStrategy.IGNORE` for restores |
| `update` / `editOrDelete` | Edit-or-delete in a transaction | Reads current row and applies a change function |
| `setPosition` | One-column update | Does not restamp `updated_at`; safe after a sync pull |
| `deleteForBook` | Wipe marks when the file no longer holds them | By `book_id` |
| `moveBook` | Re-point retained marks to the new book identity | By old/new `book_id` |

The `position` column is intentionally separate from sync state: it is the reader's page number, written with a raw SQL `UPDATE` that cannot restamp `updated_at`, so a sync pull cannot be mistaken for a local edit.

**Section sources**
- [BookAnnotation.kt:1-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L1-L184)

### Highlight tint and decoration mapping
`HighlightTint` enumerates six tints whose names match liseur-sync's palette exactly. Keeping the names in sync with storage avoids silent rewriting: a colour arriving from another device must have a name here or it would be rewritten on the way in. The companion object exposes `DEFAULT = YELLOW` and `fromName(name)` which falls back to yellow when the stored name is unknown.

`List<BookAnnotation>.toDecorations()` converts persisted annotations into `Decoration` objects for the navigator. It deliberately skips BOOKMARK and BOOK_NOTE entries (bookmarks are drawn by the corner ribbon; book notes deliberately have no passage). Each valid highlight builds a `Decoration.Style.Highlight` using the stored tint name and an inactive active flag.

`BookAnnotation.locator()` parses the stored `locator_json` JSON string into a Readium `Locator`. When parsing fails, it returns null so a corrupt row degrades gracefully rather than breaking rendering.

`BookAnnotation.noteLocator()` returns a locator whose `text.highlight` is filled from the stored `text` field when the locator itself lacks a highlight and the passage text is present. This guarantees editing a mark's note still has passage context even when the locator was stored without it.

**Section sources**
- [Annotations.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/Annotations.kt#L1-L85)

### Highlight palette configuration (ADR 0026)
`HighlightPalette` is a presentation-layer concept that holds the set of colours currently offered (`offered`) and the colour assigned to a plain highlight or a note with no explicit tint (`default`). Its rules:

- `shown` is the ordered filter of `HighlightTint.entries` that are in `offered`, preserving declaration order so muscle memory based on position is preserved.
- `isEmpty` signals the bar needs a plain action instead of chips.
- `passageNoteTint` is the first shown colour, falling back to `default` when the palette is empty so note creation remains possible.
- `chipsFor(active)` appends the currently active mark's own colour when it is not in `shown`, so a mark made before a colour was unticked can always be recoloured back.
- `toggled(tint)` returns a new palette with the given tint added or removed.
- `of(offeredNames, defaultName)` sanitises stored values: unknown names are dropped silently, an absent set means "never chose" (three defaults returned), and an explicitly empty set is honoured as "none".

The palette lives at the app level (`AppSettings`), deliberately not inside `ReaderPrefs`, because a scheme that changed between books would make marks unfindable.

**Section sources**
- [HighlightPalette.kt:1-101](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/HighlightPalette.kt#L1-L101)
- [ADR 0026:1-142](file://docs/adr/0026-a-configurable-highlight-palette.md#L1-L142)

### Note editor (ADR 0068)
`NoteEditor` is a full-screen dialog painted with the reading theme, replacing the previous Material alert dialog that discarded edits on dismiss. Layout top-to-bottom: close button, title, Save (which becomes Remove note when clearing); the highlighted passage folded to four lines with the mark's colour stripe down its side; optional colour chips when the palette offers more than one; the text field; and a formatting toolbar over the keyboard.

Responsibilities:

- Tracks a draft in `TextFieldValue` saved via `rememberSaveable` so the draft survives activity recreation.
- Computes `dirty` only when the text differs from `initialNote` or the tint differs; saving unchanged words preserves the original body while the tint changes.
- Saving an empty body over an existing note clears the note (leaving a plain highlight); on a book note the row disappears.
- On exit with unsaved changes, confirms Discard or Keep editing.
- Opens the input focused with the keyboard up, sentence capitalisation and autocorrect on.
- Applies Markdown styling through `NoteFormatting` and `NoteMarkdownTransformation`.

**Section sources**
- [NoteEditor.kt:1-386](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteEditor.kt#L1-L386)
- [ADR 0068:1-62](file://docs/adr/0068-notes-are-written-full-screen-in-light-markdown.md#L1-L62)

### Markdown subset (NoteMarkdown and NoteRendering)
`NoteMarkdown` defines a small, well-bounded subset of Markdown: bold (`**`), italic (`*` or `_`), headings (`#`–`######`), bullet lists (`-`), numbered lists (`1.`) and block quotes (`>`). Line breaks are preserved as typed. Unclosed markers and markers not sitting next to a word stay literal, so arithmetic such as `2 * 3 * 4` is unaffected.

Parsing produces:

- `Line` entries describing each line's kind (TEXT, HEADING, BULLET, NUMBERED, QUOTE), indent, content range, number/delimiter, bullet and heading level.
- `Emphasis` ranges for inline bold/italic pairs.
- Escape positions so `\*` and similar escapes are not interpreted.

`NoteMarkdown.editorStyles(text)` returns styles suitable for the editor visual transformation: it keeps characters in place and dims marker characters alongside bold/italic spans. `NoteMarkdown.render(note)` returns the text with markers stripped plus the styles to apply — what readers without Markdown support see is the raw text, including any non-standard extensions typed by companions.

`NoteRendering.noteAnnotated` builds an `AnnotatedString` from the rendered output, mapping styles to `SpanStyle` (bold, italic, quiet, marker, and three heading sizes). `NoteMarkdownTransformation` applies editor styles during typing with an identity `OffsetMapping` so the cursor never jumps.

**Section sources**
- [NoteMarkdown.kt:1-314](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteMarkdown.kt#L1-L314)
- [NoteRendering.kt:1-45](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteRendering.kt#L1-L45)

### Note sheet (ADR 0027)
A mark carrying a note opens `NoteSheet` instead of the action row, because the reader wants to read the words first. The bottom sheet shows the quoted and italicised passage with a colour stripe down its left side, the full note (rendered through `noteAnnotated`), creation/edition stamps, the available colour chips, Share, Delete and Edit.

Design points:

- Painted in the reading theme instead of Material colours — a white sheet over a black page at night would be a lamp in the face.
- Recolouring does not close the sheet; the changing stripe is the confirmation.
- Stamps come from `created_at` (milliseconds) and `updated_at` (microseconds), reconciled once in `NoteText.edited` so events within a minute count as one sitting.
- Share sends the passage followed by the note — different from the bar, which shares the passage alone.

**Section sources**
- [NoteSheet.kt:1-232](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteSheet.kt#L1-L232)
- [ADR 0027:1-61](file://docs/adr/0027-a-tapped-note-opens-as-a-note.md#L1-L61)

### Bookmark ribbons (ADR 0007)
`BookmarkRibbon` renders a small ribbon hanging from the page's top edge when the page is bookmarked. It draws a shaped path with a notch and a faint centre hairline so it does not read as a flat block on dark themes. A vertical drag beyond a threshold toggles the bookmark — the Kindle gesture — and the progress of the pull is animated with a spring on devices that can draw it. On electronic paper, animation is skipped entirely and the ribbon simply appears, avoiding dozens of full refreshes of the corner.

The touch target is a fixed-size box larger than the ribbon so the surrounding area stays fully clickable. The label is exposed through semantics for accessibility.

**Section sources**
- [BookmarkRibbon.kt:1-156](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/BookmarkRibbon.kt#L1-L156)

### Smart text actions (selection classification)
`SmartTextActions` classifies a short selection using Android's `TextClassificationManager`. Eligibility is checked first: trimmed length between 2 and 120 characters, at most two lines, and CR/LF pairs counted carefully. Classification runs on the IO dispatcher and maps detected entity types (URL, ADDRESS, EMAIL, PHONE, DATETIME, FLIGHT) to `SmartEntityKind`, filtering out NaN scores below the minimum confidence threshold.

The primary entity is selected by highest confidence score, then alphabetically by entity type. From the resulting `TextClassification`, actions with an icon or a non-blank title are mapped to `SmartSelectionAction` values whose `onInvoke` sends the platform `PendingIntent` with the appropriate background-activity-start mode per Android version.

`rememberSmartSelectionActions` holds results per input text/language-tags pair and rewrites `onInvoke` to call the caller's callback after the platform action, letting the selection toolbar dismiss itself cleanly.

**Section sources**
- [SmartTextActions.kt:1-181](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SmartTextActions.kt#L1-L181)

### Selection toolbar sheet (ADR 0047, ADR 0049)
`SelectionToolbarSheet` hosts the horizontal action row behind a modal bottom sheet. It delegates to `ReadingSelectionActions`, passing the `HighlightPalette` and callbacks for toggling tint membership and changing the default tint. Width is capped using `contentWidthCap(windowWidth())` so the sheet never overflows narrow screens.

ADR 0047 restricted the default bar to one colour (yellow) and placed Read aloud and Translate behind a More button. That approach introduced a second popup that could steal taps and dismiss selections prematurely. ADR 0049 amended it: Translate and Read aloud now stay in the horizontally scrolling main row, keeping the bar's fixed height and avoiding a second popup that could dismiss a live WebView selection. The one-colour default remains unchanged. The design decision also rejected growing the bar into a tall list because the bar is positioned from a fixed height and must never cover the selected words.

**Section sources**
- [SelectionToolbarSheet.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/SelectionToolbarSheet.kt#L1-L39)
- [ADR 0047:1-44](file://docs/adr/0047-the-selection-bar-keeps-one-colour-and-a-more.md#L1-L44)
- [ADR 0049:1-23](file://docs/adr/0049-selection-actions-stay-in-main-row.md#L1-L23)

### Android text intents (sharing, dictionary lookup, search, AI prompts)
`TextIntents` centralises all outbound text handling derived from a selection:

- `Context.shareText` posts a plain-text share intent wrapped in a chooser.
- `Context.lookUpExternally` tries `ACTION_PROCESS_TEXT` first; if no handler responds, it falls back to opening the configured dictionary site in the browser.
- `browserLookupTerm` selects a whole one-line phrase of up to five words, otherwise the first word, because a long multi-line passage cannot be a dictionary entry.
- `openDictionaryEntry` navigates to the Dictionary URL entry page.
- `citationText` appends source attribution (title, authors) to shared notes.
- `processTextIntent` and `webSearchIntent` build standard intents consumed by downstream helpers.
- `selectionWebsiteIntent` builds a VIEW intent for selection website handlers registered by providers.
- `Context.askAiPrompt` composes the question Ask Brave and Duck.ai receive: known book details, chapter, language (displayed in the app locale when different), the quoted passage, and an anti-spoiler instruction — all joined with spaces.
- `canHandleSelectionIntent` / `launchSelectionIntent` wrap intent dispatch with a `ActivityNotFoundException` fallback that shows a toast.
- `Context.copySelection` writes to the system clipboard and, on pre-API-33 devices, shows a copied confirmation.

**Section sources**
- [TextIntents.kt:1-140](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/TextIntents.kt#L1-L140)

## Architecture Overview

```mermaid
sequenceDiagram
    participant User as "Reader user"
    participant Chrome as "Selection chrome"
    participant Actions as "SmartTextActions"
    participant Sheet as "SelectionToolbarSheet"
    participant Palette as "HighlightPalette"
    participant DB as "BookAnnotationDao"
    participant Nav as "Navigator"
    participant Sync as "liseur-sync / server"

    User->>Chrome: "Select passage"
    Chrome->>Actions: "classifySelectionText(trimmed)"
    Actions-->>Chrome: "List of SmartSelectionAction"
    Chrome->>Sheet: "Show actions + tint chips"
    Sheet->>Palette: "chipsFor(active)"
    alt "Tap Highlight chip"
        Sheet->>DB: "upsert(BookAnnotation)"
        DB-->>Nav: "toDecorations() -> Decoration"
        Nav-->>User: "Painted highlight"
        DB->>Sync: "push updated_at"
    else "Tap Note"
        Sheet->>Chrome: "Open NoteEditor"
        Chrome->>DB: "save note with tint"
    else "Tapped mark already has note"
        Chrome->>User: "Open NoteSheet (not the bar)"
    end
```

**Diagram sources**
- [SmartTextActions.kt:1-181](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SmartTextActions.kt#L1-L181)
- [SelectionToolbarSheet.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/SelectionToolbarSheet.kt#L1-L39)
- [HighlightPalette.kt:1-101](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/HighlightPalette.kt#L1-L101)
- [BookAnnotation.kt:1-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L1-L184)
- [Annotations.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/Annotations.kt#L1-L85)
- [NoteSheet.kt:1-232](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteSheet.kt#L1-L232)

## Detailed Component Analysis

### Pipeline: selection → decoration → persistence

```mermaid
flowchart TD
    Start(["User selects text"]) --> Eligible{"Eligible for classification?"}
    Eligible -->|No| ShowBar["Show selection bar"]
    Eligible -->|Yes| Classify["classifySelectionText(context, text)"]
    Classify --> Entities["Map entities -> SmartEntityKind"]
    Entities --> Actions["Build SmartSelectionAction list"]
    Actions --> ShowBar
    ShowBar --> Choose{"Which action?"}
    Choose -->|Highlight| BuildLoc["locator() from locator_json"]
    BuildLoc --> Decor["toDecorations() -> Decoration[]"]
    Decor --> Persist["BookAnnotationDao.upsert()"]
    Persist --> Push["Push updated_at to liseur-sync/server"]
    Choose -->|Note| Editor["NoteEditor (full-screen)"]
    Editor --> StoreNote["Persist note + tint"]
    Choose -->|Bookmark| Ribbon["Toggle BookmarkRibbon"]
    Choose -->|Smart| Invoke["Run platform PendingIntent"]
```

**Diagram sources**
- [Annotations.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/Annotations.kt#L1-L85)
- [BookAnnotation.kt:1-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L1-L184)
- [SmartTextActions.kt:1-181](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SmartTextActions.kt#L1-L181)
- [BookmarkRibbon.kt:1-156](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/BookmarkRibbon.kt#L1-L156)

### Highlight style management flow

```mermaid
flowchart TD
    Stored["Stored 'offered' names + 'default' name"] --> Of["HighlightPalette.of(names, default)"]
    Of --> Sanitise["Drop unknown names; keep empty set as none"]
    Sanitise --> Shown["shown = entries filtered by offered"]
    Shown --> Chips["chipsFor(active)"]
    ActiveIn{"active in shown?"}
    ActiveIn -->|Yes| BaseChips["Use shown"]
    ActiveIn -->|No| AppendOwn["Append active to end of shown"]
    AppendOwn --> Draw["Draw chips for this mark"]
    BaseChips --> Draw
    Draw --> Toggle{"Chip tapped"}
    Toggle -->|Add| AddSet["offered + tint"]
    Toggle -->|Remove| RemoveSet["offered - tint"]
    AddSet --> Persist["Store new set"]
    RemoveSet --> Persist
```

**Diagram sources**
- [HighlightPalette.kt:1-101](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/HighlightPalette.kt#L1-L101)

### Note editor interaction flow

```mermaid
flowchart TD
    Open(["Open NoteEditor(passage, initialNote, initialTint)"]) --> Draft["rememberSaveable TextFieldValue"]
    Draft --> TintState["tintName from initialTint?.name"]
    TintState --> Dirty{"value != initialNote OR tint changed?"}
    Dirty -->|No| CloseClean["Dismiss immediately"]
    Dirty -->|Yes| Confirm{"On back/close"}
    Confirm -->|Keep editing| Stay["Stay in editor"]
    Confirm -->|Discard| Dismiss["Call onDismiss"]
    Dirty --> Save{"Save clicked"}
    Save --> Clearing{"canClear AND value.isBlank()"}
    Clearing -->|Yes| Clear["onSave(initialNote, tint=null)"]
    Clearing -->|No| Trim["trimEnd() + onSave(value.text.trim(), tint)"]
    Save --> Commit["One sync write for words+tint"]
```

**Diagram sources**
- [NoteEditor.kt:1-386](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteEditor.kt#L1-L386)

### Note rendering composition

```mermaid
classDiagram
    class NoteMarkdown {
        <<object>>
        +parse(text) Parsed
        +editorStyles(text) List~Styled~
        +render(note) Rendered
        +enum LineKind
        +data Emphasis
        +data Line
        +data Parsed
        +enum Style
        +data Styled
        +data Rendered
    }

    class NoteRendering {
        +noteAnnotated(note, quiet) AnnotatedString
    }

    class NoteMarkdownTransformation {
        +filter(text) TransformedText
        +equals(other) Boolean
        +hashCode() Int
    }

    NoteRendering --> NoteMarkdown : "calls render()/editorStyles()"
    NoteMarkdownTransformation --> NoteMarkdown : "computes editor styles"
```

**Diagram sources**
- [NoteMarkdown.kt:1-314](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteMarkdown.kt#L1-L314)
- [NoteRendering.kt:1-45](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteRendering.kt#L1-L45)

### Smart classification flow

```mermaid
flowchart TD
    Input["Selection text"] --> CheckLen{"trimmed length in 2..120 AND <= 2 lines?"}
    CheckLen -->|No| Empty["Return empty list"]
    CheckLen -->|Yes| Api{"SDK >= P ?"}
    Api -->|No| Empty
    Api -->|Yes| Call["TextClassificationManager.classifyText"]
    Call --> Scores["Build entity -> score map"]
    Scores --> Filter{"Any score >= MIN_ENTITY_CONFIDENCE?"}
    Filter -->|No| Empty
    Filter -->|Yes| Select["selectPrimaryEntity by highest score, then name"]
    Select --> Map["mapEntityTypeToKind"]
    Map --> Build["Filter actions with icon or title, take 1"]
    Build --> Done["Return List of SmartSelectionAction"]
```

**Diagram sources**
- [SmartTextActions.kt:1-181](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SmartTextActions.kt#L1-L181)

## Dependency Analysis

```mermaid
graph LR
    AT["Annotations.kt"] --> HK["HighlightTint (same file)"]
    AT --> BK["BookAnnotation.kt"]
    AT --> LOC["org.readium.r2.shared.publication.Locator"]
    DEC["DECORATION_GROUP"] --> AT

    HP["HighlightPalette.kt"] --> HK
    NE["NoteEditor.kt"] --> HM["NoteMarkdown.kt"]
    NE --> HF["NoteFormatting"]
    NE --> HP
    NE --> HT["HighlightTint"]
    NR["NoteRendering.kt"] --> HM
    NS["NoteSheet.kt"] --> NR
    NS --> NT["NoteText / NoteSheetActions"]
    BR["BookmarkRibbon.kt"] --> RT["ReaderTheme"]
    STA["SmartTextActions.kt"] --> SCM["TextClassificationManager"]
    STS["SelectionToolbarSheet.kt"] --> HP
    STS --> RSA["ReadingSelectionActions"]
    TI["TextIntents.kt"] --> CLIP["ClipboardManager"]
    TI --> DICT["DictionaryUrl"]
    BKD["BookAnnotationDao"] --> ENT["BookAnnotation entity"]
```

**Diagram sources**
- [Annotations.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/Annotations.kt#L1-L85)
- [HighlightPalette.kt:1-101](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/HighlightPalette.kt#L1-L101)
- [NoteEditor.kt:1-386](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteEditor.kt#L1-L386)
- [NoteMarkdown.kt:1-314](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteMarkdown.kt#L1-L314)
- [NoteRendering.kt:1-45](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteRendering.kt#L1-L45)
- [NoteSheet.kt:1-232](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteSheet.kt#L1-L232)
- [BookmarkRibbon.kt:1-156](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/BookmarkRibbon.kt#L1-L156)
- [SmartTextActions.kt:1-181](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SmartTextActions.kt#L1-L181)
- [SelectionToolbarSheet.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/SelectionToolbarSheet.kt#L1-L39)
- [TextIntents.kt:1-140](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/TextIntents.kt#L1-L140)
- [BookAnnotation.kt:1-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L1-L184)

### Coupling observations

- The decoration layer depends on both `HighlightTint` (presentation) and `BookAnnotation` (persistence), bridging the two concerns through the tint name string.
- `HighlightPalette` only depends on `HighlightTint` and is unaware of persistence; it is purely a presentation concern. Persistence of the chosen set happens at the settings layer.
- `NoteMarkdown` is pure Kotlin with no Compose dependencies, making it testable on the JVM independently of UI.
- `SmartTextActions` depends only on Android framework APIs and is isolated from Compose except for the remembered helper.
- `TextIntents` depends on `DictionaryUrl` for URL construction and on the clipboard/system services; it contains no state.
- The DAO is the sole persistence dependency of the annotations subsystem.

**Section sources**
- [Annotations.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/Annotations.kt#L1-L85)
- [HighlightPalette.kt:1-101](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/HighlightPalette.kt#L1-L101)
- [NoteMarkdown.kt:1-314](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteMarkdown.kt#L1-L314)
- [SmartTextActions.kt:1-181](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SmartTextActions.kt#L1-L181)
- [TextIntents.kt:1-140](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/TextIntents.kt#L1-L140)
- [BookAnnotation.kt:1-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L1-L184)

## Performance Considerations

- Decoration creation is O(n) over the annotation list and guards bookmark and book-note rows early to skip work. Locator parsing uses `runCatching` so a single malformed row does not abort the whole batch.
- `HighlightPalette.shown` is computed from `entries.filter(...)`; it is cheap but should be computed once per palette instance rather than per frame. The `offered` set is immutable (replaced via `copy`) so recomposition only reruns when the set genuinely changes.
- `NoteMarkdown.parse` scans every line and performs regex matching per line; note bodies are typically short paragraphs, so the cost is negligible relative to text layout. The emphasis pass recurses into opened/closed ranges rather than scanning repeatedly.
- `rememberSmartSelectionActions` caches results per `(text, languageTags)` key, so rapid reselections of identical text do not re-invocation the platform classifier. Classification itself runs on the IO dispatcher and is wrapped in `runCatching` to swallow missing service errors.
- On e-ink paths, `BookmarkRibbon` disables spring animation and `NoteEditor` uses plain ink instead of a translucent wash, avoiding repeated half-alpha redraws.
- The notebook query `observeLibraryNotes()` sorts by `COALESCE(note_updated_at, note_created_at, created_at) * 1000`, normalising the mixed millisecond/microsecond timestamp columns in one index-friendly expression.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

### Anchors shift after EPUB repagination
Highlights are attached to CFIs embedded in the Readium `Locator` JSON stored in `locator_json`. Repagination (changing font size, margins, or the device density) can move those CFIs so a stored locator no longer resolves to the original spot. Mitigations:

- Always build a fresh `Locator` when creating an annotation rather than copying a stale one.
- If a locator parses but maps to an unexpected location, rebuild the passage text and store it in the `text` column; `toDecorations` will still paint a highlight using the stored tint, and `noteLocator` will restore the highlight text for editing.
- When a sync pull arrives with a new locator, use `BookAnnotationDao.update(id) { ... }` to rewrite just the affected row instead of replacing the whole object read earlier — the DAO's transactional `update` reads the current row and applies the change on top, protecting against lost edits.

**Section sources**
- [Annotations.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/Annotations.kt#L1-L85)
- [BookAnnotation.kt:1-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L1-L184)

### A remote server returns different CFIs
Because the wire carries a locator rather than a page offset, a server that repaginates or renumbers chapters may return a locator that does not match a locally stored one. Strategy:

- Use the row's `id` for identity, not the locator. `sync` queries are keyed on `id` (`where id = :id`), and `nextBackupPage` paginates by `(book_id, id)`, so differing locators do not prevent reconciliation.
- Prefer `update(id, change)` for partial merges: it reads the current row and calls your transformer once, so you can swap the `locatorJson` while preserving `note`, `tint`, `chapter` and other fields untouched.
- For position alignment only, use `setPosition(id, position)`. This raw `UPDATE` cannot restamp `updated_at`, so it is safe to run after a pull without pretending the row was edited.
- Export via `all()` / `firstBackupPage()` / `nextBackupPage()` and compare `id` and `book_id` rather than comparing locator strings.

**Section sources**
- [BookAnnotation.kt:1-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L1-L184)

### Creating a highlighted annotation with a note
Flow summary:

1. A user selection triggers `classifySelectionText` to determine whether a smart action applies, and the chrome offers the tint chips from `HighlightPalette.chipsFor(active)`.
2. Tapping a colour chip asks the DAO to insert or replace a `BookAnnotation` whose `kind` is `HIGHLIGHT`, `tint` is the tint name, and `locatorJson` comes from the selection's locator.
3. The navigator renders it via `toDecorations()`.
4. Opening the note editor records `note`, `noteCreatedAt`/`noteUpdatedAt`, and `updated_at` (microseconds, sent verbatim to liseur-sync as `client_ts`).
5. When the body is cleared, `noteLocator` returns the passage text for editing; saving an empty body removes the note while retaining the highlight.

Relevant code paths: `SmartTextActions.classifySelectionText`, `HighlightPalette.chipsFor` / `passageNoteTint`, `BookAnnotationDao.upsert`, `Annotations.toDecorations`, `NoteEditor` save closure, `NoteMarkdown` and `NoteRendering`.

**Section sources**
- [SmartTextActions.kt:1-181](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/SmartTextActions.kt#L1-L181)
- [HighlightPalette.kt:1-101](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/HighlightPalette.kt#L1-L101)
- [BookAnnotation.kt:1-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L1-L184)
- [Annotations.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/Annotations.kt#L1-L85)
- [NoteEditor.kt:1-386](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteEditor.kt#L1-L386)
- [NoteRendering.kt:1-45](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteRendering.kt#L1-L45)

### Editing an existing note
1. Tap the annotated passage. Because the mark carries a note, the reader opens `NoteSheet` instead of the action row (ADR 0027).
2. Press Edit to launch the full-screen `NoteEditor` pre-filled with the stored `note` and `tint`.
3. Changes are kept in a `rememberSaveable` draft; leaving without changes closes immediately, leaving with changes asks Discard or Keep editing.
4. Save writes the edited text and the tint in one write; if the body is unchanged, the original note text is preserved so the tint-only change does not stamp the row as edited.
5. The editor's formatting toolbar uses `NoteFormatting.toggle`/`active`/`continueList`; line continuations auto-indent on Enter.

**Section sources**
- [NoteSheet.kt:1-232](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteSheet.kt#L1-L232)
- [NoteEditor.kt:1-386](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteEditor.kt#L1-L386)
- [ADR 0027:1-61](file://docs/adr/0027-a-tapped-note-opens-as-a-note.md#L1-L61)
- [ADR 0068:1-62](file://docs/adr/0068-notes-are-written-full-screen-in-light-markdown.md#L1-L62)

### Exporting annotations
- `BookAnnotationDao.all()` returns every row ordered by `book_id, created_at` for a single-device backup.
- For large libraries, page through `firstBackupPage()` (32 rows) and then `nextBackupPage(lastBook, lastId)` until the stream is exhausted.
- Restore with `insertMissing(annotations)`; duplicate `id` values are ignored, which makes importing the same file twice harmless and prevents a stale backup from overwriting a locally rewritten note.
- `observeLibraryNotes()` projects annotations into `LibraryNote` (title, author, chapter, passage, body, locatorJson, tint) ordered by latest note activity — useful for generating a human-readable notebook export.
- `annotatedBooks()` and `bookKeysWithPrefix(prefix)` let cleanup routines find marks retained under synthetic keys.

**Section sources**
- [BookAnnotation.kt:1-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L1-L184)

### Known constraints and their rationale

| Constraint | Where enforced | Reason |
|---|---|---|
| Anchors may shift after EPUB repagination | `locatorJson` / `noteLocator` | CFIs are positional; repagination relocates content |
| Selection bar keeps one colour by default | `HighlightPalette.DEFAULT_OFFERED = YELLOW`, `ADR 0047` | Keeps the bar from becoming wider than the selected sentence |
| Selection actions stay in the main row | `SelectionToolbarSheet` + `ADR 0049` | Avoids a second popup that could dismiss a live WebView selection |
| Tapped note opens the note screen | `NoteSheet` + `ADR 0027` | A noted mark wants reading first, not a bar hiding the note |
| Unknown tint names are dropped, not refused | `HighlightPalette.of` | A name with no swatch has nothing to offer; storage compatibility takes priority |
| Mark-colour absence is visible | `HighlightPalette.chipsFor` | Appends the active mark's colour to the end so it cannot be lost |
| Empty palette still allows highlighting | `passageNoteTint` falls back to `default` | A setting must not remove the ability to mark a passage |
| Note content stored verbatim, format applied only by Liseur | `NoteMarkdown.render` + `NoteRendering` | Other clients and servers see raw Markdown-like markers |
| `updated_at` microseconds sent verbatim | `updated_at` column + doc comment | liseur-sync byte-level deduplication requires a fixed stamp |

**Section sources**
- [HighlightPalette.kt:1-101](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/HighlightPalette.kt#L1-L101)
- [Annotations.kt:1-85](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/Annotations.kt#L1-L85)
- [BookAnnotation.kt:1-184](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookAnnotation.kt#L1-L184)
- [ADR 0027:1-61](file://docs/adr/0027-a-tapped-note-opens-as-a-note.md#L1-L61)
- [ADR 0047:1-44](file://docs/adr/0047-the-selection-bar-keeps-one-colour-and-a-more.md#L1-L44)
- [ADR 0049:1-23](file://docs/adr/0049-selection-actions-stay-in-main-row.md#L1-L23)
- [ADR 0068:1-62](file://docs/adr/0068-notes-are-written-full-screen-in-light-markdown.md#L1-L62)

## Conclusion
The annotation subsystem separates concerns cleanly: `BookAnnotation` and the DAO own persistence; `HighlightTint` and `HighlightPalette` own colour semantics at the storage boundary; `toDecorations` is the only bridge that maps annotations onto navigator decorations; `NoteMarkdown` / `NoteRendering` keep formatting pure and reversible; `NoteEditor` and `NoteSheet` isolate writing and reading states; `BookmarkRibbon` owns page-level position marking; `SmartTextActions` delegates detection to the platform; and `TextIntents` centralises every outbound text action. The documented design decisions explain why the palette is a presentation concern, why the selection bar stays compact and row-based, why notes open in a dedicated screen, and why anchor stability depends on identifiers rather than locator strings. Together these pieces form a pipeline where user selection, storage, sync boundaries and rendering are each traceable and recoverable even when remote servers return divergent CFIs.