# EPUB Rendering & Navigation

<cite>
**Referenced Files in This Document**   
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [PageSwaps.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageSwaps.kt)
- [NavigatorMoves.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/NavigatorMoves.kt)
- [SectionScreenProgress.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/SectionScreenProgress.kt)
- [ChapterStep.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/ChapterStep.kt)
- [GoToSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GoToSheet.kt)
- [0020-fixed-layout-reading-settings.md](file://docs/adr/0020-fixed-layout-reading-settings.md)
- [0022-pinch-on-the-page.md](file://docs/adr/0022-pinch-on-the-page.md)
- [0036-the-footer-counts-screens.md](file://docs/adr/0036-the-footer-counts-screens.md)
- [0037-the-footers-corners-are-settings.md](file://docs/adr/0037-the-footers-corners-are-settings.md)
</cite>

## Table of Contents
1. Introduction
2. Project Structure
3. Core Components
4. Architecture Overview
5. Detailed Component Analysis
6. Dependency Analysis
7. Performance Considerations
8. Troubleshooting Guide
9. Conclusion

## Introduction
This document explains how the reader renders an EPUB and moves through it. The central screen hosts a Readium navigator, decides which page is currently composed, maps user gestures to page-turn or scroll commands, measures the number of screens on each resource, and displays position indicators. Four architecture decision records (ADRs) explain why key behaviors exist: fixed-layout books cannot use some reflowable settings, pinch behavior means two different things depending on what is under the fingers, the footer counts screenfuls rather than stored positions, and each footer corner has its own per-book setting.

The reader is large; this document focuses on rendering and navigation without describing every surrounding feature. Where relevant, it points to code locations rather than including long code excerpts.

## Project Structure
The relevant code is organized around the reading surface and its chrome:

```mermaid
graph TB
    Reader["ReaderScreen<br/>Compose tree and navigator lifecycle"] --> Navigator["EpubNavigatorFragment<br/>Readium page content"]
    Reader --> PageSwaps["PageSwaps<br/>page translation bridge"]
    Reader --> SectionProg["SectionScreenProgress<br/>measure screens of current resource"]
    Reader --> ChapterStep["ChapterStep<br/>chapter buttons and numbering"]
    Reader --> GoToSheet["GoToSheet<br/>page, percentage, chapter target"]
    Navigator --> Moves["goIfShown<br/>move if still visible"]
    Reader --> ADRs["ADR 20 / 22 / 36 / 37"]
```

**Diagram sources**
- [ReaderScreen.kt:4815-4920](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4815-L4920)
- [NavigatorMoves.kt:1-15](file://app/src/main/kotlin/com/chmouel/liseur/reader/NavigatorMoves.kt#L1-L15)

## Core Components

### `ReaderScreen` builds the Compose tree that hosts the navigator
The internal composable receives the publication, the restore target, initial preferences, gesture-related flows, translation state, and actions for progress, annotations, search, and back navigation. It derives:

- Whether the book is fixed layout (`publication.metadata.layout != Layout.FIXED`).
- Effective scrolling from the reader's scroll mode and whether the book lays out vertically.
- Column count based on width class and fold posture.
- Reading-aloud state, focus-reading state, and translation availability.

The navigator fragment is kept inside a `key(columnMode, scrollMode, fontKey)` block. This matters because changing the key forces Readium to rebuild its view pager with the correct column mode and initial preferences. The host also reserves space for the reading footer above the page layout so the last line is not clipped when the footer is shown.

The activity supplies `PublicationOpener` behavior indirectly by holding `EpubNavigatorFragment`, restoring locators, and routing navigation requests through the shared listener. Screen-level helpers such as `go(nav, locator, event)`, opening-fallback resolution, and position capture live here as well.

**Section sources**
- [ReaderScreen.kt:485-610](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L485-L610)
- [ReaderScreen.kt:600-660](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L600-L660)
- [ReaderScreen.kt:4815-4920](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4815-L4920)

### Page selection and swap ordering
The reader keeps translated content separate from composition state through the page-swap bridge. For a given document URL and script run, `PageSwaps.sync` sends translation changes; the JavaScript layer reports how many swaps it holds. When the page changes or earlier content is needed again, the count drops. There are also queries for sentences that have been scrolled past, words currently shown in place of a sentence, selection intersection with swapped text, and hit-testing near marked words. The implementation names the document it applies to and ignores other documents because Readium can reuse web views between chapters.

Compositionally, the page in front is selected by the active navigator position together with the visible web view. Translation swaps are keyed by document and run, and the bridge returns stale information only when a newer value is already known. Position recording uses the resource named by the current progression rather than blindly filing every measurement, so a move does not record the wrong file's geometry under another resource.

```mermaid
sequenceDiagram
    participant UI as "ReaderScreen"
    participant Bridge as "PageSwaps"
    participant WebView as "WebView"
    participant Progress as "Progress flow"

    UI->>Bridge: "sync(url, run, from, swaps)"
    Bridge->>WebView: "evaluateJavascript(... sync ...)"
    WebView-->>Bridge: "holds fewer or null"
    Note over Bridge: "null means another document"

    Progress->>UI: "resource changed"
    UI->>UI: "record only if href matches"
    UI->>WebView: "ask section screen count"
```

**Diagram sources**
- [PageSwaps.kt:1-80](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageSwaps.kt#L1-L80)
- [ReaderScreen.kt:1850-2050](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L1850-L2050)

**Section sources**
- [PageSwaps.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageSwaps.kt#L1-L120)
- [PageSwaps.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageSwaps.kt#L120-L200)
- [ReaderScreen.kt:1850-2050](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L1850-L2050)

### Gesture dispatch
Gesture interpretation is split across several layers:

1. **Compose input.** The main pointer input happens at `PointerEventPass.Initial`, ahead of the web view. Auto-scroll tracking, footnote card positioning, and the two-finger pinch path start there. Consumption is intentionally delayed until a second finger is down so ordinary taps still reach the page.
2. **Swipe, tap zone, and edge behavior.** Swipe-based page turns, edge scrolling, held-place retirement, and predictive-back handling interact with the navigator but must respect the effective scroll mode. Effective scrolling depends on the reader's choice, the book's vertical text direction, and whether the current layout actually supports scrolling.
3. **Pinch behavior.** A pinch resolves immediately when the second finger lands: images zoom while non-image surfaces adjust text size through `ReflowScope`. Text resizing snaps to the same positions offered by the Size slider and commits once, when both fingers lift. On fixed-layout books, text resizing refuses with the same explanation as the typography sheet; image zoom still works.
4. **Auto-scroll, curl, and scroll edges.** Auto-scroll runs outside normal page turns. Curl animations freeze counting and return-to-page checks until the turn is complete. Scroll-edge turning cooperates with the page container and the navigator only while they can actually scroll or paginate.

The one helper worth highlighting directly is `goIfShown`: it guards a Readium navigator move by checking that its view is still attached. This prevents exceptions after rotation or closing, when previously loaded pages may be torn down.

```mermaid
flowchart TD
    Touch["Pointer event at Initial pass"] --> Finger{"One or more fingers?"}
    Finger -->|Only one| Normal["Let WebView handle tap,<br/>scroll, auto-scroll"]
    Finger -->|Two| Decide["What was under the first finger?"]
    Decide --> Image["Image under finger<br/>open zoom viewer"]
    Decide --> Text["Text under finger<br/>preview and snap to slider positions"]
    Text --> Lift{"Fingers lifted?"}
    Lift -->|Yes| Commit["Commit once through ReflowScope"]
    Lift -->|No| Cancel["Cancel resize target"]
    FixedLayout{"Fixed-layout book?"} -->|Yes| Refuse["Refuse text resize; show reason"]
```

**Diagram sources**
- [0022-pinch-on-the-page.md](file://docs/adr/0022-pinch-on-the-page.md)
- [ReaderScreen.kt:4815-4920](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4815-L4920)

**Section sources**
- [0022-pinch-on-the-page.md](file://docs/adr/0022-pinch-on-the-page.md)
- [NavigatorMoves.kt:1-15](file://app/src/main/kotlin/com/chmouel/liseur/reader/NavigatorMoves.kt#L1-L15)
- [ReaderScreen.kt:1299-1360](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L1299-L1360)

### Reading-mode rules
The following ADRs determine important rendering choices:

- **Fixed-layout reading settings (ADR 20).** Every preference that Readium honours only for reflowable text is disabled when a fixed-layout book is open, while showing its stored value. Background color is explicitly retained because Liseur passes explicit colors and the theme swatch affects the letterbox even on fixed layout. Spread is deliberately exposed nowhere, since adding more controls widens the issue. Chrome that follows scroll mode is now gated on the book in addition to the reader's choice; the reserved band for the footer uses a stricter rule so the footer never prints over the page.
- **Pinch on the page (ADR 22).** A pinch means either zoom the image or resize reflowable text. The meaning is settled when the second finger lands and is not revisited during movement. Text resize commits once, snaps to the slider's positions, and waits for dead-zone motion before refusing on fixed layout.
- **Footer counts screens (ADR 36).** In paginated reflowable books, the middle slot counts remaining screens left in the resource on screen, and the right edge says which screen of the whole book the reader is on. The total book length is measured incrementally by dividing the laid-out resource width by one viewport turn; resources behind the reader contribute exact screen counts, and unmeasured resources keep their origin locked on first measurement. On fixed-layout books the count comes from real page counts.
- **Footer corners are settings (ADR 37).** Each footer slot now has its own independent setting. The default reproduces the previous behavior exactly, and choosing an empty slot still claims a minimum target so it can be restored. Slots refuse incomplete numbers rather than printing misleading values from the previous section.

```mermaid
graph LR
    ADR20["ADR 20<br/>Fixed-layout reading settings"] --> Chrome["Chrome and scroll rules"]
    ADR22["ADR 22<br/>Pinch on the page"] --> Pinch["Zoom or reflow resize"]
    ADR36["ADR 36<br/>Footer counts screens"] --> FooterRight["Right edge and middle slots"]
    ADR37["ADR 37<br/>Footer corners are settings"] --> SlotSettings["Independent left, middle, right"]
    Chrome --> ReaderScreen
    Pinch --> ReaderScreen
    FooterRight --> ReaderScreen
    SlotSettings --> ReaderScreen
```

**Diagram sources**
- [0020-fixed-layout-reading-settings.md](file://docs/adr/0020-fixed-layout-reading-settings.md)
- [0022-pinch-on-the-page.md](file://docs/adr/0022-pinch-on-the-page.md)
- [0036-the-footer-counts-screens.md](file://docs/adr/0036-the-footer-counts-screens.md)
- [0037-the-footers-corners-are-settings.md](file://docs/adr/0037-the-footers-corners-are-settings.md)

**Section sources**
- [0020-fixed-layout-reading-settings.md](file://docs/adr/0020-fixed-layout-reading-settings.md)
- [0022-pinch-on-the-page.md](file://docs/adr/0022-pinch-on-the-page.md)
- [0036-the-footer-counts-screens.md](file://docs/adr/0036-the-footer-counts-screens.md)
- [0037-the-footers-corners-are-settings.md](file://docs/adr/0037-the-footers-corners-are-settings.md)

### Section-level and chapter-level position indicators

#### Screen-level measure
`SectionScreenProgress.of(web)` asks the book's document for viewport width, resource span, and scroll offset. It rejects scrolled mode, vertical writing mode, tiny reported widths, and implausibly large screen counts. Otherwise it computes how many screenfuls the resource contains by rounding once from the span, then divides the offset by that recovered width. The result is `SectionScreens(screen, screens)`, both numbered within the current resource.

`ReaderScreen.measureSectionScreens` polls briefly to let the layout settle, refuses answers from a different generation or URL, and freezes while a page curl is running. Only when the current progression resource matches is the measurement recorded against that resource's share of the book. This avoids skewing the estimated total with geometry from another file.

```mermaid
flowchart TD
    Start(["Start measureSectionScreens"]) --> CheckView{"WebView shows<br/>current locator?"}
    CheckView -->|No| Clear["sectionScreens = null"]
    CheckView -->|Yes| Ask["Ask document for geometry"]
    Ask --> Curl{"Page curl running?"}
    Curl -->|Yes| Freezes["Keep previous figure"]
    Curl -->|No| GenCheck{"Generation matches?"}
    GenCheck -->|No| Discard["Discard and ask again"]
    GenCheck -->|Yes| Match{"Progression resource matches?"}
    Match -->|No| Skip["Do not record against other resource"]
    Match -->|Yes| Record["Record screens for this resource"]
```

**Diagram sources**
- [SectionScreenProgress.kt:1-170](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/SectionScreenProgress.kt#L1-L170)
- [ReaderScreen.kt:1850-2180](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L1850-L2180)

**Section sources**
- [SectionScreenProgress.kt:1-170](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/SectionScreenProgress.kt#L1-L170)
- [ReaderScreen.kt:1850-2180](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L1850-L2180)

#### Chapter navigation
Chapter navigation stops at the chapters the book names; nameless cover or title entries are not navigational chapters. Forward button jumps to the next chapter's first position; backward button restarts the current chapter if past its first position, otherwise goes to the previous chapter. Chapter numbering uses the 1-based index of the chapter whose range includes the position. A pending-step class avoids double-jump: while a jump is in flight and the reader has not reported elsewhere, subsequent taps count from where the last jump started, with patience limiting how long that assumption lasts.

```mermaid
flowchart TD
    Current["Current position"] --> Direction{"Forward or Back?"}
    Direction -->|Forward| NextChapter["Next chapter first position"]
    Direction -->|Back| PastFirst{"Past first position?"}
    PastFirst -->|Yes| Restart["Restart current chapter"]
    PastFirst -->|No| Previous["Previous chapter first position"]
```

**Diagram sources**
- [ChapterStep.kt:1-68](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/ChapterStep.kt#L1-L68)

**Section sources**
- [ChapterStep.kt:1-68](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/ChapterStep.kt#L1-L68)

### Go to page and percentage
`GoToSheet` opens one coordinated dialog with two tabs:

- **Chapters tab.** Shows all named chapters with a title filter. Tapping selects the chapter destination.
- **Position tab.** Starts with the current label — a page or percentage depending on how the sheet opened. Confirming an unchanged field goes nowhere. The reader confirms a page, a relative move, or a percentage.

The opening type controls the initial field contents, so switching from a page readout seeds a page, and a percentage readout seeds a percent. The sheet holds query and answer state carefully so composing underneath does not reset them.

**Section sources**
- [GoToSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GoToSheet.kt#L1-L200)

### Endpaper continuation
When a series ends or is finished, `ReaderScreen` overlays a dedicated endpaper box instead of the normal page overlay. It shows the title, author, finish state, time spent, and any next-volume details, and routes taps back to the library or to the next volume. The normal page-composition path is preserved behind it, so returning leaves the reader where they stopped.

**Section sources**
- [ReaderScreen.kt:4815-4920](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4815-L4920)

## Architecture Overview
The reader is a composition root around a fragment hosting the navigator. It translates preferences into Readium settings, converts gestures into moves, measures and aggregates screen geometry, and publishes progress. Page translations ride on top of the rendered page through a JavaScript bridge, while the footer, tooltips, and go-to sheet compose around the same navigator reference.

```mermaid
graph TB
    Reader["ReaderScreen"] --> KeyedHost["key(columnMode, scrollMode, fontKey)"]
    KeyedHost --> EpubHost["AndroidFragment<EpubNavigatorFragment>"]
    EpubHost --> EpubNav["EpubNavigatorFragment"]
    Reader --> Measures["measureSectionScreens"]
    Reader --> Translate["PageSwaps"]
    Reader --> Footer["Footer figures from SectionScreenProgress"]
    Reader --> GoTo["GoToSheet"]
    Reader --> Chapter["ChapterStep"]
    Reader --> ADR["ADR 20 / 22 / 36 / 37 rules"]
    EpubNav --> NavMove["goIfShown(locator or link)"]
```

**Diagram sources**
- [ReaderScreen.kt:4815-4920](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4815-L4920)
- [NavigatorMoves.kt:1-15](file://app/src/main/kotlin/com/chmouel/liseur/reader/NavigatorMoves.kt#L1-L15)

## Detailed Component Analysis

### How page content is kept in composition
The actual page content lives in `EpubNavigatorFragment`. `ReaderScreen` remembers that fragment, exposes it to child composables, and keys the fragment host on the column mode, scroll mode, and font key. That key change is what causes Readium to rebuild the view pager with the intended page width and text size. The host also consumes insets for Readium and registers the current navigator for readers and inspectors.

Translation updates are applied through `PageSwaps`, which names the document URL, run, and starting index. The JS layer stores the original text per node and applies edits from the end so offsets do not drift. Queries can tell which sentence is being scrolled past, which words replace it, and whether a point near a marked word should open speak-through behavior.

**Section sources**
- [ReaderScreen.kt:600-660](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L600-L660)
- [ReaderScreen.kt:4815-4920](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4815-L4920)
- [PageSwaps.kt:1-120](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageSwaps.kt#L1-L120)

### How user gestures become reader moves
Several components feed the navigator, but the single shared guard is `goIfShown`. Any navigation request built from a locator or link calls this helper so a stale navigator no longer throws. Higher layers decide which gesture leads to which action:

- Horizontal swipe or pagination command becomes a locator move.
- Edge touch becomes scrolling or edge turner action.
- Pinch settles on image zoom or reflow resize.
- Auto-scroll increments position through the navigator unless paused.
- Page curl freezes measurements until the animation settles.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Compose as "Compose pointer input"
    participant Gesture as "Swipe / Tap / Pinch / Edge"
    participant Screen as "ReaderScreen move helpers"
    participant Nav as "EpubNavigatorFragment"

    User->>Compose: "Touch sequence"
    Compose->>Gesture: "Classify gesture"
    Gesture->>Screen: "Resolve target locator"
    Screen->>Nav: "goIfShown(locator)"
    Nav-->>Screen: "success or false"
    Screen->>Screen: "Issue or cancel issued move"
```

**Diagram sources**
- [NavigatorMoves.kt:1-15](file://app/src/main/kotlin/com/chmouel/liseur/reader/NavigatorMoves.kt#L1-L15)
- [ReaderScreen.kt:1299-1360](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L1299-L1360)

**Section sources**
- [NavigatorMoves.kt:1-15](file://app/src/main/kotlin/com/chmouel/liseur/reader/NavigatorMoves.kt#L1-L15)
- [ReaderScreen.kt:1299-1360](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L1299-L1360)

### Position recording and counting
Screen counting is deliberately decoupled from stored positions:

- **Screen count.** Measured only for a paginated reflowable resource on screen. The denominator is estimated over all resources seen at the current shape, while the numerator is the number of measured screens behind the reader plus one.
- **Stable position.** Still expressed in Readium positions, used for bookmarks, scrubber, go-to pills, and synchronization.
- **Footer wording.** The slash in the screen estimate is visually distinguished from the stable-position percentage printed elsewhere.
- **Recording condition.** A screen measurement is recorded only when the current progression resource matches the resource the navigator shows. A move may publish the navigator before the progression catches up, so the progress path later asks again.

```mermaid
stateDiagram-v2
    [*] --> Waiting
    Waiting --> Valid : "document reports width"
    Valid --> Frozen : "page curl starts"
    Frozen --> Valid : "curl settles"
    Valid --> Recalculating : "layout or move"
    Recalculating --> Stable : "previous and current agree"
    Stable --> Record : "progression resource matches"
    Record --> Waiting
    Recalculating --> Waiting : "different URL or generation"
```

**Diagram sources**
- [SectionScreenProgress.kt:1-170](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/SectionScreenProgress.kt#L1-L170)
- [ReaderScreen.kt:1850-2180](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L1850-L2180)

**Section sources**
- [SectionScreenProgress.kt:1-170](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/SectionScreenProgress.kt#L1-L170)
- [ReaderScreen.kt:1850-2180](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L1850-L2180)

### Chapter and page targets in the Go to dialog
`GoToSheet` chooses its initial field from the opening source and offers three navigation styles from one place:

- Go to a named chapter.
- Go to a specific page of the book.
- Move forward or backward by a number of pages.
- Enter a percentage of the whole book.

The chapters list filters by title and scrolls to the current chapter when possible. The position field opens selected so the first typed character replaces the old value, confirming nothing goes nowhere. Both tabs are drawn in one modal bottom sheet so switching does not lose partial input.

**Section sources**
- [GoToSheet.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GoToSheet.kt#L1-L200)

### Why these behaviors were chosen
| Behavior | Decision record | Practical consequence |
|---|---|---|
| Fixed-layout preferences are disabled except where they work | [0020-fixed-layout-reading-settings.md](file://docs/adr/0020-fixed-layout-reading-settings.md) | Color swatches and spread exposure are handled explicitly; chrome scroll mode is gated on the book too |
| Pinch means either image zoom or reflow resize | [0022-pinch-on-the-page.md](file://docs/adr/0022-pinch-on-the-page.md) | The meaning is decided when the second finger lands; commit once; refuse silently on fixed layout with a message |
| Footer middle and right edge count screenfuls | [0036-the-footer-counts-screens.md](file://docs/adr/0036-the-footer-counts-screens.md) | Position sync is unaffected; the total is measured incrementally and can change as more resources are measured |
| Each footer corner has its own setting | [0037-the-footers-corners-are-settings.md](file://docs/adr/0037-the-footers-corners-are-settings.md) | Defaults reproduce the previous footer; missing figures are blank rather than wrong; slot ownership makes tapping predictable |

**Section sources**
- [0020-fixed-layout-reading-settings.md](file://docs/adr/0020-fixed-layout-reading-settings.md)
- [0022-pinch-on-the-page.md](file://docs/adr/0022-pinch-on-the-page.md)
- [0036-the-footer-counts-screens.md](file://docs/adr/0036-the-footer-counts-screens.md)
- [0037-the-footers-corners-are-settings.md](file://docs/adr/0037-the-footers-corners-are-settings.md)

## Dependency Analysis
Navigation touches three main boundaries:

- **Compose side:** gesture input, state holders, and footers.
- **Readium side:** `EpubNavigatorFragment` owns page rendering and location changes.
- **Document geometry side:** scripts inside the web view report viewport and scroll data used by `SectionScreenProgress`.

```mermaid
graph TB
    Compose["ReaderScreen composition"] --> Gesture["Pinch / swipe / edge"]
    Compose --> Navigator["EpubNavigatorFragment"]
    Navigator --> Locator["Locator and Link"]
    Navigator --> Web["WebView"]
    Web --> Measure["SectionScreenProgress SCRIPT"]
    Compose --> Translation["PageSwaps"]
    Compose --> Footer["SectionScreenProgress + ChapterStep"]
```

**Diagram sources**
- [ReaderScreen.kt:4815-4920](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4815-L4920)
- [SectionScreenProgress.kt:80-140](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/SectionScreenProgress.kt#L80-L140)
- [NavigatorMoves.kt:1-15](file://app/src/main/kotlin/com/chmouel/liseur/reader/NavigatorMoves.kt#L1-L15)

**Section sources**
- [ReaderScreen.kt:4815-4920](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4815-L4920)
- [SectionScreenProgress.kt:1-170](file://app/src/main/kotlin/com/chmouel/liseur/reader/progress/SectionScreenProgress.kt#L1-L170)

## Performance Considerations
The rendering path involves a Compose tree, a fragment, a web view, and occasional JavaScript queries. Important characteristics include:

- Avoid recomposing expensive pages. The navigator host is keyed only on `columnMode`, `scrollMode`, and `fontKey`, so unrelated UI changes do not force Readium to recreate it. Large compositions should be separated from that key.
- Do not call document measurement on every frame. `measureSectionScreens` polls a small fixed number of times, requires the layout generation to be stable, freezes during page curl, and refuses results from another URL.
- Keep document queries cheap and idempotent. `PageSwaps` names the document and run, so older callbacks are ignored or reset.
- Batch reflows. Both the Size slider and the pinch gesture commit once rather than per intermediate value, so there is one anchor-and-restore operation per change.
- Watch JVM method sizes. `ReaderScreen` is extremely large and combines lifecycle, gesture, translation, annotation, dictionary, read-aloud, image dimming, vendor refresh, positioning, footer, and chrome logic. Splitting concerns reduces compile cost and profiling noise around this single function.
- Use appropriate profiling toggles. Because this area executes JavaScript and performs frequent navigation, disable unnecessary instrumentation while profiling: keep tracing and source-map flags off unless a trace requires them, so the profile reflects real reader cost. There is no direct `includeSourceInformation`/`includeTraceMarkers` symbol in the reader files reviewed, so treat these as general profiler advice for the rendering path rather than named fields in this file.

[No sources needed since this section provides general guidance derived from analyzed files]

## Troubleshooting Guide

### Pages look stuck or update late
- Verify the layout generation is steady. `measureSectionScreens` discards answers if the reader rebuilt the page while the question was outstanding.
- Check whether a page curl is still running; counts freeze while the animation is in progress.
- Confirm the progression resource matches the navigator URL before expecting a recording.

**Section sources**
- [ReaderScreen.kt:1850-2180](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L1850-L2180)

### Footers print over the page
The reserved band for the footer is computed before layout, using the same lineHeight the footer draws with. Vertical-text books keep that band so the book does not reflow on open. If chrome scroll mode and container scroll mode ever diverge, the footer can overlap the page. Recheck the rules that derive each.

**Section sources**
- [0020-fixed-layout-reading-settings.md](file://docs/adr/0020-fixed-layout-reading-settings.md)
- [ReaderScreen.kt:4815-4920](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4815-L4920)

### Pinch resizes text unexpectedly on a fixed-layout book
That refusal is intentional under ADR 22. The pill appears instead of committing, and image zoom remains available. If a fixed-layout book does not show the refusal, check that the dead-zone motion test is answered consistently by both halves of the gesture.

**Section sources**
- [0022-pinch-on-the-page.md](file://docs/adr/0022-pinch-on-the-page.md)

### Footer shows a page count that does not move per turn
In a reflowable book the footer counts screenfuls, not stored positions. A short chapter displayed large can take several turns on one stored position. That is the intended fix from ADR 36. A scrolled book hides the footer and shows numbers in the chrome instead.

**Section sources**
- [0036-the-footer-counts-screens.md](file://docs/adr/0036-the-footer-counts-screens.md)

### Navigation throws after rotation or going back
`goIfShown` prevents moving a detached navigator. Callers should route through that helper rather than calling the navigator directly.

**Section sources**
- [NavigatorMoves.kt:1-15](file://app/src/main/kotlin/com/chmouel/liseur/reader/NavigatorMoves.kt#L1-L15)

## Conclusion
Rendering and navigation in the reader center on a keyed navigator host, a safe move guard, careful page translation swapping, and a screen-based measure that complements stored positions. The four referenced ADRs justify the major visual and interaction decisions: respecting fixed-layout limits, giving pinch one clear meaning at a time, making the footer count what a thumb counts, and letting each footer corner express the reader's own preference. Keeping page measurement stable, committing reflows once, and keeping large state logic away from the navigator key are the main levers for avoiding jank.

[No sources needed since this section summarizes without analyzing additional files]