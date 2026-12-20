# Context Window, Glossary Overrides & Post-Processing Polish

<cite>
**Referenced Files in This Document**
- [MoxhiContext.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt)
- [MoxhiDialogueText.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueText.kt)
- [MoxhiGlossary.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt)
- [MoxhiPolish.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt)
- [MoxhiTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt)
- [MoxhiPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt)
- [MoxhiSettingsRows.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt)
- [MoxhiReaderHooks.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt)
- [MoxhiBeamSearch.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt)
- [MoxhiOnnxTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt)
- [MY_CHANGES.md](file://MY_CHANGES.md)
- [moxhimit.md](file://docs/fork/moxhimit.md)
- [MoxhiContextTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContextTest.kt)
- [MoxhiDialogueTextTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueTextTest.kt)
- [MoxhiGlossaryTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossaryTest.kt)
- [MoxhiPolishTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolishTest.kt)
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

This document explains three cooperating helpers that sit around the ONNX decoding loop of the MoxhiMT fork: the **context window** (`MoxhiContext`), the **glossary override table** (`MoxhiGlossary`), and the **post-processing polish pipeline** (`MoxhiPolish`). It also documents the dialogue-aware sentence boundary detector (`MoxhiDialogueText`) that keeps spoken lines intact.

The goal is to make clear *why* each helper exists, *what invariant it guarantees*, and *where its configuration lives*. The reader integration point is deliberately shallow: the upstream `TranslationService.usesContext` returns `true` and the reader never needs to be changed. All toggle switches live in the fork's own `MoxhiPreferences` / `MoxhiSettingsRows` pair, and the polished output is injected back into the page through `MoxhiReaderHooks`.

The documentation follows the fork's convention documented in `MY_CHANGES.md`: every new behaviour is a small, toggleable hook that disappears when turned off, so a future merge of the upstream repo remains possible.

[No sources needed since this section summarizes without analyzing specific files]

## Project Structure

All four helpers live under the same package and are used from a small set of callers. The diagram below shows the real import relationships between the helpers and their consumers.

```mermaid
graph TB
    subgraph "Fork Settings"
        Pref["MoxhiPreferences<br/>stores contextWindow, termsRevision"]
        Rows["MoxhiSettingsRows<br/>renders toggle rows"]
        Hooks["MoxhiReaderHooks<br/>retranslate + italicDialogue"]
    end

    subgraph "Decoding Pipeline"
        Service["MoxhiTranslationService<br/>translate() + model() + postProcess()"]
        Onnx["MoxhiOnnxTranslator<br/>jointSource, beamWidth"]
        Beam["MoxhiBeamSearch<br/>beam search"]
    end

    subgraph "Pre/Post Helpers"
        Context["MoxhiContext<br/>sentences() + tail()"]
        Glossary["MoxhiGlossary<br/>apply(), encode(), decode()"]
        Polish["MoxhiPolish<br/>repair(source, answer)"]
        Dialogue["MoxhiDialogueText<br/>quotedRanges(), annotated()"]
    end

    Pref --> Service
    Pref --> Glossary
    Rows --> Pref
    Hooks --> Pref
    Hooks --> Dialogue
    Service --> Onnx
    Onnx --> Beam
    Service --> Context
    Service --> Glossary
    Service --> Polish
    Context --> Dialogue
```

**Diagram sources**
- [MoxhiContext.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L1-L90)
- [MoxhiGlossary.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L1-L117)
- [MoxhiPolish.kt:1-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L1-L111)
- [MoxhiDialogueText.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueText.kt#L1-L72)
- [MoxhiTranslationService.kt:1-520](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L520)
- [MoxhiPreferences.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L1-L151)
- [MoxhiReaderHooks.kt:1-125](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt#L1-L125)

**Section sources**
- [MoxhiContext.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L1-L90)
- [MoxhiGlossary.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L1-L117)
- [MoxhiPolish.kt:1-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L1-L111)
- [MoxhiDialogueText.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueText.kt#L1-L72)
- [MoxhiTranslationService.kt:1-520](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L520)
- [MoxhiPreferences.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L1-L151)
- [MoxhiReaderHooks.kt:1-125](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt#L1-L125)

## Core Components

### MoxhiContext — the sliding conversation window

`MoxhiContext` is an `internal object` (no state, shared across calls). Its job is two-fold:

1. Split arbitrary input into sentences based on terminators (`。！？…` plus `.!?…`) while carrying closing quotes and brackets along with the sentence they terminate.
2. Validate whether a *reply* can safely supply a contextual "tail" — the last sentence of a joint source–answer pair — to be prepended to the next request.

Key constants:

| Name | Value | Meaning |
|---|---|---|
| `RESERVE` | `8` | Positions reserved in a joint source so the model does not shift attention away from the last real token; these slots are used only by the encoder side and do not apply to the output. |
| `MAX_PARTS` | `64` | Upper bound on the number of parts produced from a reply; prevents unbounded splitting. |
| `TERMINATORS` | `۔！？.!?…` | Characters accepted as sentence boundaries. |
| `CLOSERS` | `”"')）»」』` | Closing quotes/brackets taken along with the terminator they close. |

The invariant enforced by `tail(reply, parts)` is strict: the split reply must contain *exactly* as many parts as were asked for, the trailing part must contain at least one letter or digit, and the trimmed trailing part (after stripping trailing closers) must itself end on a terminator. If any of these fail, `null` is returned — and the caller interprets a null tail as "the model refused the joint input", falling back to translating the sentence alone.

**Section sources**
- [MoxhiContext.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L1-L90)

### MoxhiDialogueText — dialogue-aware boundary detection

`MoxhiDialogueText` tracks paired quotation marks across six shapes: straight `"` ↔ `"`, curly `“` ↔ `”`, and corner brackets `「` ↔ `」`, `『` ↔ `』`. It exposes:

- `quotedRanges(text): List<IntRange>` — the list of index ranges that fall inside a matched pair. Unmatched openers are skipped entirely.
- `annotated(text, italicFamily)` — builds an `AnnotatedString` where every quoted span gets an italic `SpanStyle` applied, using a font family that genuinely slants and covers Vietnamese letters. An optional `italicFamily` overrides the ambient style because the theme's serif italic may be near-upright and miss a Vietnamese letter.

Why this matters for readability in novels: without this pass the renderer would chop dialogue mid-quote, producing broken lines such as `"…nói rằng…` on one line and `...` on the next. Dialogue stays on one visual block, which also keeps highlight selection and read-aloud segmentation coherent.

**Section sources**
- [MoxhiDialogueText.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueText.kt#L1-L72)

### MoxhiGlossary — per-book term-to-translation overrides

`MoxhiGlossary` is the mechanism that keeps character names and book-specific terms written the same way everywhere. A single entry is a `MoxhiTerm(source, found, wanted)`:

- `source` — the exact string appearing in the Chinese original.
- `found` — what the *model itself* produces for that bare term when translated alone; recorded once when the term was added, never guessed by the app. This makes replacement safe: we swap a rendering the model really emits, not a word the app hopes for.
- `wanted` — the form the reader prefers.

Lookup during `apply(source, answer, terms)`:

1. Filter to terms where `usable(term)` — non-blank `source`/`wanted`, a `found` shape of at least 2 characters different from `wanted`, and a `source` different from `wanted`.
2. Keep only terms whose `source` substring appears in the *original* `source` text — this is the safety rule that prevents short Vietnamese fragments from being rewritten elsewhere in the sentence.
3. Build rules for both `term.found` and `term.source` (deduplicated), filtering out anything equal to `term.wanted` or shorter than `MIN_FOUND` (2).
4. Sort rules by pattern length descending so a longer name wins over a shorter overlap.
5. One left-to-right pass: once a range is swapped, `at` jumps past it and the region is never revisited. This guarantees a term cannot rewrite text another term just produced, and the longest matching shape wins.

`matchesBoundary` ensures replacements do not occur inside a neighboring word (non-HAN letter/digit adjacency on either side blocks the match), protecting embedded words such as brand names or Hán Việt compounds.

Persistence is JSON via `encode`/`decode`: an array of `{source, found, wanted}` objects, with any unreadable entry dropped instead of throwing.

**Section sources**
- [MoxhiGlossary.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L1-L117)

### MoxhiPolish — post-processing rules after decoding

`MoxhiPolish.repair(source, answer)` applies punctuation repairs without changing words. Three mechanical problems are observed frequently (~1 in 5 answers on phones):

- Straight `"` instead of typographic `"` `"` — reads wrong in Vietnamese and breaks the dialogue-italic matcher.
- Sentences that simply stop with no ending mark.
- An opening quote left empty and unfilled.

`repair` chains three passes:

1. `trim()` and collapse runs of two-or-more spaces into a single space.
2. `curlyQuotes(text)` — turns straight `"` into alternating `“`/`"` pairs; existing typographic marks are left untouched.
3. `dropEmptyQuote(text)` — drops a quote opened at the very end and never spoken. If the quote body is empty and there is still something before it, the dangling mark is removed rather than filling it with invented text.
4. `ending(source, text)` — if the trimmed Chinese source ends with a terminator, place the corresponding Vietnamese mark (converted through `roman`) at the end of the Vietnamese answer. For a sentence ending in a closer quote, the mark is placed *inside* the closer. If the answer already ends on a terminator or opens with a colon/opening-quote opener, nothing is added — otherwise a full stop is appended.

The ordering guarantee is crucial: polish runs *before* glossary replacement. Polish touches only punctuation shape, never words, so it cannot interfere with later substitution. Polish must also be idempotent — running it again yields the same result, which matters because the service logs every time a repair fires but the value flows forward unchanged.

**Section sources**
- [MoxhiPolish.kt:1-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L1-L111)

## Architecture Overview

The decoding pipeline composes these helpers in a fixed order. The sequence diagram below traces one `translate(passage, ...)` call from the reader down to the final Vietnamese string.

```mermaid
sequenceDiagram
    participant Reader as "ReaderScreen / Sheet"
    participant Service as "MoxhiTranslationService"
    participant Onnx as "MoxhiOnnxTranslator"
    participant Beam as "MoxhiBeamSearch"
    participant Ctx as "MoxhiContext"
    participant Pol as "MoxhiPolish"
    participant Gl as "MoxhiGlossary"

    Reader->>Service: translate(passage, source, target, context, book)
    Service->>Service: validate SOURCE/TARGET
    alt contextWindow enabled
        Service->>Ctx: tail(context, expectedParts)
        Ctx-->>Service: tail or null
        Service->>Onnx: translate(text=passage, context=tail)
    else contextWindow disabled
        Service->>Onnx: translate(text=passage, context=null)
    end
    Onnx->>Beam: beamDecode(encodedInput)
    Beam-->>Onnx: raw ids
    Onnx-->>Service: raw answer string
    Service->>Pol: repair(passage, output)
    Pol-->>Service: polished answer
    Service->>Gl: apply(passage, polished, terms)
    Gl-->>Service: glossed answer
    Service-->>Reader: final Vietnamese sentence
```

**Diagram sources**
- [MoxhiTranslationService.kt:201-520](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L201-L520)
- [MoxhiContext.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L1-L90)
- [MoxhiPolish.kt:1-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L1-L111)
- [MoxhiGlossary.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L1-L117)

**Section sources**
- [MoxhiTranslationService.kt:201-520](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L201-L520)

## Detailed Component Analysis

### Context Window Flow: `usesContext = true` propagation

The reader integration point is minimal because the fork only has to return `true` from `usesContext`; the upstream machinery (`TranslationService.usesContext` → `SentenceRequests.context` → `TranslationContext.window`) already supplies the previous sentences. The fork consumes them via the `context` argument passed into `translate(...)` and then conditionally forwards them to the ONNX decoder.

```mermaid
flowchart TD
    Start(["usesContext(s)"]) --> Check{"preferences.contextWindow.value?"}
    Check -->|false| ReturnFalse["return false"]
    Check -->|true| ReturnTrue["return true"]
    ReturnTrue --> ModelKey["model() appends '-ctx1'"]
    ModelKey --> CacheId["cache identity changes"]
    ReturnFalse --> NoSuffix["no suffix appended"]
```

**Diagram sources**
- [MoxhiTranslationService.kt:1-520](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L520)
- [MoxhiPreferences.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L1-L151)

When `contextWindow` is enabled:

- `usesContext(s)` returns `true`, so the reader sends the accumulated previous sentences into `context`.
- `MoxhiTranslationService.translate` conditionally passes `context` to `translator().translate(...)` only when `preferences.contextWindow.value` is true.
- `MoxhiOnnxTranslator.jointSource` concatenates the upstream window with the current passage, keeping the last few sentences within the position limit minus `RESERVE = 8` reserved slots. Splitting starts at the window head via `boundToPositions` so the sentence being translated is not cut off.
- The model's reply is parsed with `MoxhiContext.sentences` and only the *last part* is kept as the tail, and only if the part count matches exactly and the tail is a valid terminal-punctuated sentence. If counts mismatch, the model is considered to have merged sentences and the fallback path re-translates the single sentence alone.
- Enabling/disabling toggles the cache key suffix `-ctx1` in `MoxhiTranslationService.model`, so no stale cached result leaks across devices.

**Section sources**
- [MoxhiContext.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L1-L90)
- [MoxhiTranslationService.kt:1-520](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L520)
- [moxhimit.md:1-200](file://docs/fork/moxhimit.md#L1-L200)

### Dialogue Boundary Detection: quoted line integrity

Dialogue detection relies on pairing known openers with their closers and scanning left to right. When an opener is found, the search looks for its matching closer; if none is found, the opener is treated as plain text. Two consecutive dialogues within one sentence each produce a separate range.

```mermaid
flowchart TD
    At(["at = 0"]) --> Look["look up CLOSERS[text[at]]"]
    Look --> HasCloser{"Is a closer mapped?"}
    HasCloser -->|No| Advance["at++"] --> EndCheck{"at < length?"}
    HasCloser -->|Yes| Search["indexOf(closer, at+1)"]
    Search --> Found{"Found?"}
    Found -->|No| Advance --> EndCheck
    Found -->|Yes| Record["record range(at..end)"] --> SetAt["at = end + 1"] --> EndCheck
    EndCheck -->|Yes| Look
    EndCheck -->|No| Done(["return ranges"])
```

**Diagram sources**
- [MoxhiDialogueText.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueText.kt#L1-L72)

**Section sources**
- [MoxhiDialogueText.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueText.kt#L1-L72)

### Glossary Replacement Algorithm

The replacement algorithm is a greedy left-to-one-pass scan sorted by pattern length. Because the scan advances `at` past any consumed region, previously substituted text is never scanned again, preventing one term from rewriting another term's output. Longest-match-first ordering prevents a shorter name fragment from hijacking a longer one.

```mermaid
flowchart TD
    Start(["apply(source, answer, terms)"]) --> Filter["filter usable + source.contains(term.source)"]
    Filter --> ActiveEmpty{"Any active terms?"}
    ActiveEmpty -->|No| ReturnAnswer["return answer"]
    ActiveEmpty -->|Yes| Rules["build rules: found+source -> wanted<br/>sorted by pattern length desc"]
    Rules --> Scan["scan answer left-to-right"]
    Scan --> Match{"Region matches rule?"}
    Match -->|Yes| Replace["output append wanted<br/>at += pattern.length"] --> Scan
    Match -->|No| Append["output append answer[at]<br/>at++"] --> Scan
    Scan --> Done(["return built string"])
```

**Diagram sources**
- [MoxhiGlossary.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L1-L117)

**Section sources**
- [MoxhiGlossary.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L1-L117)

### Polish Ordering and Idempotency

Polish runs first in `postProcess`, then glossary runs second. Neither stage mutates the other's domain: polish touches punctuation shape, glossary swaps whole-word substrings bounded by non-letter/digit edges.

```mermaid
flowchart TD
    Input(["raw beam output"]) --> Trim["trim + collapse multi-spaces"]
    Trim --> Curly["curlyQuotes(): \" -> “/”"]
    Curly --> Empty["dropEmptyQuote(): remove dangling trailing opener"]
    Empty --> Ending["ending(): append terminator from source"]
    Ending --> PolishOut["polished answer"]
    PolishOut --> Glossary["glossary apply(source, polished, terms)"]
    Glossary --> Final["final answer or throw Empty"]
```

**Diagram sources**
- [MoxhiPolish.kt:1-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L1-L111)
- [MoxhiTranslationService.kt:330-360](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L330-L360)

**Section sources**
- [MoxhiPolish.kt:1-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L1-L111)
- [MoxhiTranslationService.kt:330-360](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L330-L360)

### Concrete Examples

#### Example 1 — Define a glossary entry

A glossary entry is stored as a JSON array entry with three keys: `source` (the exact Chinese appearance), `found` (what the model outputs for the bare term), and `wanted` (the preferred rendering). Decoding tolerates malformed entries by dropping them silently. Adding a term records the model's own bare-term output as `found` — note `learnTerm` calls `translateWith(..., applyGlossary = false)` so updating an existing term does not record the old glossary replacement as `found`.

See: `MoxhiGlossary.decode(json)`, `MoxhiTranslationService.learnTerm`, `MoxhiPreferences.addTerm`.

**Section sources**
- [MoxhiGlossary.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L1-L117)
- [MoxhiTranslationService.kt:1-520](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L520)
- [MoxhiPreferences.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L1-L151)

#### Example 2 — Verify a quoted line stays unbroken

`MoxhiDialogueText.quotedRanges("He said \"Hello\" and left")` returns a single `IntRange` covering the quoted segment. For mixed-quote text like `"“走吧。”他说道「快一点」又说『别回头』"`, three ranges are detected for the three paired segments. An unmatched opener such as `"He said "go then""` returns no ranges.

See: `MoxhiDialogueTextTest`.

**Section sources**
- [MoxhiDialogueTextTest.kt:1-49](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueTextTest.kt#L1-L49)
- [MoxhiDialogueText.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueText.kt#L1-L72)

#### Example 3 — Enable context mode and confirm the cached key changes

When `preferences.contextWindow.value` is true, `usesContext` returns true and `model()` appends the `-ctx1` suffix to the cache identity; when false, no suffix is appended. Any change to the context window therefore forces a re-translate, because the cached key differs.

See: `MoxhiTranslationService.model`, `MoxhiTranslationService.usesContext`.

**Section sources**
- [MoxhiTranslationService.kt:1-520](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L520)

#### Example 4 — Run polish on an untrimmed beam output

`MoxhiPolish.repair` trims the raw output, collapses whitespace runs of two or more spaces into a single space, normalizes straight quotes to typographic ones in alternating fashion, drops a trailing empty-opening quote, and — when the Chinese source ends with a terminator — appends the corresponding Vietnamese mark inside the sentence-closing quote. If the answer is empty after repair, `TranslationError.Empty` is thrown.

See: `MoxhiPolishTest`, `MoxhiTranslationService.postProcess`.

**Section sources**
- [MoxhiPolishTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolishTest.kt)
- [MoxhiPolish.kt:1-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L1-L111)

### Cross-Reference: `moxhimit-settings` and `moxhimit-reader-hooks`

**Toggles — `MoxhiPreferences` / `MoxhiSettingsRows`**

Every switch lives in the fork's private `SharedPreferences` store (`mymoxhimt`), isolated so a backup or sync from the original app never has to know about it:

| Switch | Key | Default | Effect |
|---|---|---|---|
| `bilingual` | `bilingual` | `true` | Shows the original sentence above the translation. |
| `simplifyReading` | `simplify_reading` | `true` | Renders books in simplified characters. |
| `italicDialogue` | `italic_dialogue` | `false` | Wraps quoted dialogue in real italics on translated pages. |
| `modelChoice` | `model_set` | `MOXHI60` | Which downloadable model set translates. |
| `contextWindow` | `context_window` | `false` | Sends preceding sentences into the model (sliding window). |
| `terms` / `terms_revision` | `terms` / `terms_revision` | `[]` / `0` | Per-book term table and cache-identity revision. |

`MoxhiSettingsRows` renders the UI rows that call `set*` on the preferences instance.

**Injection point — `MoxhiReaderHooks`**

`rememberLatestTranslationSettings(moxhiSwitches, qtSwitches, textFixStore, appSettingsStore)` combines the fork's switches — including `contextWindow`, `termsRevision`, and `italicDialogue` — into a `PageTranslationSettingsSnapshot`. Changes to any of these trigger a re-translate through `MoxhiRetranslatePageEffect`, whose `LaunchedEffect` observes the snapshot, resolves the active mode, and calls `onChangeTranslation(nextMode.source, nextMode.target)`. The `italicDialogue` flow feeds `MoxhiDialogueText.annotated` so polished output is rendered with dialogue italics.

**Section sources**
- [MoxhiPreferences.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L1-L151)
- [MoxhiSettingsRows.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt#L1-L200)
- [MoxhiReaderHooks.kt:1-125](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt#L1-L125)

## Dependency Analysis

```mermaid
classDiagram
    class MoxhiContext {
        <<object>>
        +const RESERVE = 8
        -const MAX_PARTS = 64
        +sentences(text) List~String~
        +tail(reply, parts) String?
        -endsSentence(text) Boolean
        -add(parts, part) void
    }

    class MoxhiDialogueText {
        <<object>>
        -const CLOSERS map
        +quotedRanges(text) List~IntRange~
        +annotated(text, italicFamily) AnnotatedString
    }

    class MoxhiGlossary {
        <<object>>
        -const MIN_FOUND = 2
        +apply(source, answer, terms) String
        -isWordChar(c) Boolean
        -matchesBoundary(text, at, pattern) Boolean
        -usable(term) Boolean
        +encode(terms) String
        +decode(json) List~MoxhiTerm~
    }

    class MoxhiPolish {
        <<object>>
        -const OPEN = '"'
        -const CLOSE = '"'
        +repair(source, answer) String
        -curlyQuotes(text) String
        -dropEmptyQuote(text) String
        -ending(source, text) String
        -roman(mark) Char
    }

    class MoxhiTranslationService {
        +val id : String
        +val label : Int
        +usesContext(s) Boolean
        +translate(...) String
        +model(s) String?
        +postProcess(...) String
        +learnTerm(...) Boolean
        +withModelSession(...) T
    }

    class MoxhiPreferences {
        +contextWindow : StateFlow~Boolean~
        +terms : StateFlow~List~MoxhiTerm~~
        +termsRevision : StateFlow~Int~
        +setContextWindow(value) void
        +addTerm(term) void
        +removeTerm(term) void
    }

    MoxhiTranslationService --> MoxhiContext : "parses joint tail"
    MoxhiTranslationService --> MoxhiPolish : "repairs punctuation"
    MoxhiTranslationService --> MoxhiGlossary : "swaps terms"
    MoxhiTranslationService --> MoxhiPreferences : "reads switches"
    MoxhiDialogueText --> MoxhiPolish : "operates on same text"
    MoxhiContext --> MoxhiDialogueText : "terminator parsing"
```

**Diagram sources**
- [MoxhiContext.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L1-L90)
- [MoxhiDialogueText.kt:1-72](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueText.kt#L1-L72)
- [MoxhiGlossary.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L1-L117)
- [MoxhiPolish.kt:1-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L1-L111)
- [MoxhiTranslationService.kt:1-520](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L520)
- [MoxhiPreferences.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L1-L151)

**Section sources**
- [MoxhiContext.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L1-L90)
- [MoxhiGlossary.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L1-L117)
- [MoxhiPolish.kt:1-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L1-L111)
- [MoxhiTranslationService.kt:1-520](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L520)

## Performance Considerations

Several explicit performance characteristics are documented:

- **Position budget**: the model sees at most `maxPositionEmbeddings` positions; earlier context helps only when short and kept out of the way of the target sentence. Hence the window is split conservatively and only the *last* validated part is used.
- **`RESERVE = 8` reserved slots**: left unused in a joint source so the model's attention does not shift off the last real token.
- **Split direction**: the window is cut from the *head* using `boundToPositions`, preserving N leading positions so the sentence being translated is not truncated at the tail.
- **Double decode cost**: when `contextWindow` is enabled and the model's reply refuses to split back apart (part count mismatch), the sentence is retranlated alone. The measured hit rate is significant (for example, 7–12 out of 16 sentences across sets in the shipped speed-test list).
- **Measured slowdowns**: enabling context roughly doubles latency per sentence (e.g., MoxhiMT-60 goes from ~1.97 s to ~4.70 s median on a Samsung SM-G991B).
- **Join refusal fallback**: when tail validation fails, the cost is an additional decode (~2 seconds) but the result is correct rather than displaying a half-sentence or cross-contamination.
- **Idempotent polish**: polish is safe to run repeatedly; it costs O(n) over the answer but never alters words, so it cannot cascade.
- **Longest-match-first glossary**: one left-to-right pass, `O(answer_length)` overall, with no re-scanning of replaced regions.
- **Model session reuse**: `withModelSession` keeps the translator session open across calls inside a block so multi-sentence runs measure translation rather than re-reading hundreds of megabytes per sentence.

**Section sources**
- [MoxhiContext.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L1-L90)
- [moxhimit.md:1-200](file://docs/fork/moxhimit.md#L1-L200)
- [MoxhiPolish.kt:1-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L1-L111)
- [MoxhiGlossary.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L1-L117)
- [MoxhiTranslationService.kt:1-520](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L520)

## Troubleshooting Guide

Common issues and where to look:

| Symptom | Likely cause | Where to check |
|---|---|---|
| Dialogue lines break mid-quote | Unmatched opener or missing closer in the model output | `MoxhiDialogueText.quotedRanges` — unmatched openers stay plain |
| Tail text shows a half-sentence | Reply part count mismatch; `tail` returns null and falls back | `MoxhiContext.tail` validates part count, letter presence, terminal punctuation |
| Stale cached translation when toggling context | Missing cache-key suffix | `MoxhiTranslationService.model` appends `-ctx1` when `contextWindow` is true |
| Term replacement happens on unrelated words | Term present in another sentence | `MoxhiGlossary.apply` filters `source.contains(term.source)` |
| Term rewritten inside a longer name | Boundary check failure | `MoxhiGlossary.matchesBoundary` blocks intra-word matches |
| Polish adds a period where it shouldn't | Source has no terminator | `MoxhiPolish.ending` skips when the source itself lacks a terminator |
| Empty-dangling quote left on screen | Opening quote with no content at end of sentence | `MoxhiPolish.dropEmptyQuote` removes it |
| Glossary update records old rendering | `found` captured after prior glossary | `learnTerm` calls `translateWith(..., applyGlossary = false)` |
| Translations disappear after switching model | Saved cache cleared and new `model()` identity | `switchModel` clears `savedTranslations` before emitting new choice |

Log tags emitted during normal operation (never shown in UI text): `moxhi-polish` ("repaired"), `moxhi-glossary` ("applied"), and `moxhi-run` (`set=… ms=… src=… ctx=… joint=… rssKb=…` per decoded sentence). These let you diagnose tail-refusal rates and per-set timing without instrumenting the app.

**Section sources**
- [MoxhiPolish.kt:1-111](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolish.kt#L1-L111)
- [MoxhiGlossary.kt:1-117](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossary.kt#L1-L117)
- [MoxhiContext.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L1-L90)
- [MoxhiTranslationService.kt:1-520](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L1-L520)
- [moxhimit.md:1-200](file://docs/fork/moxhimit.md#L1-L200)

## Conclusion

The three helpers around ONNX decoding solve three distinct readability problems, each with a narrow, verifiable contract:

- `MoxhiContext` provides a *bounded* conversation window. Its only allowed inputs are validated replies where the part count matches the query, the tail contains characters, and it ends in terminal punctuation (including closing brackets). `RESERVE = 8` protects attention on the last token, and the `-ctx1` cache key suffix keeps contextful results isolated from contextless ones.
- `MoxhiGlossary` enforces stable rendering of character names and book-specific terms. Replacements are keyed on what the model actually emits, guarded by the original-source presence rule and longest-match-first boundary checks, persisted as a simple JSON array, and applied *after* polish.
- `MoxhiPolish` repairs punctuation mechanically — quote normalization, empty-open-quote removal, and terminator placement — without ever touching words. It runs before glossary replacement and is idempotent, which is required for correctness across repeated invocations.

Because `usesContext = true` is the entire integration contract, the reader's code paths require no modification. All toggles live in `MoxhiPreferences`/`MoxhiSettingsRows`, and the polished output is re-injected into the page through `MoxhiReaderHooks`, which also drives re-translation when any setting that affects output changes.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### API surface summary

| Class / Object | Public entry points | Notes |
|---|---|---|
| `MoxhiContext` | `sentences(text)`, `tail(reply, parts)` | `internal object`; `RESERVE = 8` is the public constant. |
| `MoxhiDialogueText` | `quotedRanges(text)`, `annotated(text, italicFamily)` | Also `moxhiDialogueItalicFamily()` Composable. |
| `MoxhiGlossary` | `apply(source, answer, terms)`, `encode(terms)`, `decode(json)` | `internal object`; `MIN_FOUND = 2` is internal. |
| `MoxhiPolish` | `repair(source, answer)` | `internal object`; all helpers private. |
| `MoxhiTranslationService` | `translate(...)`, `model(...)`, `usesContext(...)`, `postProcess(...)`, `learnTerm(...)` | Holds sessions, downloads, benchmarks. |
| `MoxhiPreferences` | `contextWindow`, `terms`, `termsRevision`, setters, `addTerm`, `removeTerm` | SharedPreferences-backed flows. |

### Test references

- `MoxhiContextTest` — splits, quote-closure, tail matching/refusal, decimal dot/ellipsis corners.
- `MoxhiDialogueTextTest` — straight quotes, curly/corner pairing, adjacent dialogues, unmatched opener, annotation preservation, italic style application.
- `MoxhiGlossaryTest` — term lookup, boundary rules, encoding round-trip.
- `MoxhiPolishTest` — quote normalization, empty-quote drop, terminator placement, whitespace collapsing.

**Section sources**
- [MoxhiContextTest.kt:1-85](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContextTest.kt#L1-L85)
- [MoxhiDialogueTextTest.kt:1-49](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiDialogueTextTest.kt#L1-L49)
- [MoxhiGlossaryTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiGlossaryTest.kt)
- [MoxhiPolishTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPolishTest.kt)