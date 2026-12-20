# Reading Experience

<cite>
**Referenced Files in This Document**
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [ReaderViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt)
- [ViewedNavigator.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ViewedNavigator.kt)
- [SelectionEvents.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/SelectionEvents.kt)
- [PositionSaveDecision.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/PositionSaveDecision.kt)
- [FurthestPositionCapture.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/FurthestPositionCapture.kt)
- [PageColorScheme.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageColorScheme.kt)
- [NightImageDim.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/NightImageDim.kt)
- [UserFontResources.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/UserFontResources.kt)
- [Annotations.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/Annotations.kt)
- [NoteSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteSheet.kt)
- [HighlightPalette.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/HighlightPalette.kt)
- [FootnoteText.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteText.kt)
- [FootnoteLayout.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteLayout.kt)
- [AutoScroll.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/AutoScroll.kt)
- [AutoScrollControls.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/AutoScrollControls.kt)
- [GestureClaim.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GestureClaim.kt)
- [ReaderTapZones.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderTapZones.kt)
- [ReaderSidePane.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderSidePane.kt)
- [More sheet-related chrome files](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GoToSheet.kt)
- [FontSizeHud.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FontSizeHud.kt)
- [Endpaper.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/Endpaper.kt)
- [ExternalLinkDialog.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ExternalLinkDialog.kt)
- [ReaderPredictiveBack.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderPredictiveBack.kt)
- [ReaderFoldPosture.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderFoldPosture.kt)
- [ReaderPresence.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderPresence.kt)
- [PageTurnStyle ADR](file://docs/adr/0025-page-turn-styles.md)
- [Reader Chrome Painted on Page ADR](file://docs/adr/0031-the-readers-chrome-is-painted-on-the-page.md)
- [Brightness at the Edge ADR](file://docs/adr/0064-brightness-on-the-edge.md)
- [Footer Page Count ADRs](file://docs/adr/0029-what-a-page-is-in-the-footer.md)
- [Footer Counts Screens ADR](file://docs/adr/0036-the-footer-counts-screens.md)
- [Warm Night Themes ADR](file://docs/adr/0069-warm-night-reading-themes.md)
- [Custom Theme Colours ADR](file://docs/adr/0078-custom-reading-theme-colors.md)
- [Night Brightness and Image Dimming ADR](file://docs/adr/0082-night-reading-brightness-and-image-dimming.md)
- [Auto Scroll Controls ADR](file://docs/adr/0040-auto-scroll-controls.md)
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

The reading experience is built around one composition root for an opened EPUB: `ReaderScreen`. It does not render EPUB markup itself. Instead, it creates a Readium-based navigator, then layers the reader's own Compose controls and overlays on top or alongside it. The result is a full-screen publication view with configurable reflowable or fixed-layout pages, plus footnotes, annotations, highlights, notes, search, dictionary, read-aloud, external links, endpaper, and settings sheets.

`ReaderScreen` is the parent page that answers several questions at once:

| Concern | Responsibility |
|---|---|
| Rendering engine | Creates and owns the `EpubNavigatorFactory`-based navigator, its position events, and its move requests. |
| Navigation model | Turns taps, drags, pinches, scrolling mode, column mode, margins, orientation, side pane, and page-curl preferences into navigator commands and screen geometry. |
| Reader UI | Draws the footer, HUDs, selection toolbar, search, contents, typography sheet, endpaper, image viewer, and other overlays without becoming part of the book content. |
| User fonts | Resolves book typography and user-installed fonts for the current reader context. |
| Themes and colours | Builds a reading colour scheme so that both the page and reader chrome are painted from the same paper. |
| Annotations | Hosts highlight rectangles, bookmark ribbons, note editing, palette management, and text-action integration. |
| Footnotes | Locates footnote references and renders them below the current location when asked. |
| Focus reading | Starts a focused sentence or paragraph pass and keeps navigation consistent with it. |
| State persistence | Writes selection, furthest published position, session time, and progress through `ReaderViewModel` into database and sync repositories. |
| System features | Handles predictive back, fold posture, device presence, and image zoom while preserving gesture ownership for the page. |

Reading state flows downward from `ReaderViewModel` into the UI as streams or observable state, and flows upward through navigator listeners, selection handlers, and persistence decision logic. Database writes and sync coordination never happen inside paint functions; they are triggered by explicit events such as a completed turn, selection commit, closed book, or timer tick.

**Section sources**
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [ReaderViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1-L200)

## Project Structure

The `reader` package is organised by feature rather than by technical layer. That makes the main screen easier to describe, but also means related files live in several places.

```mermaid
graph TB
    Root["reader package"]
    Screen["ReaderScreen<br/>Entry point"]
    ViewModel["ReaderViewModel<br/>State and persistence"]
    Viewed["ViewedNavigator<br/>Navigator lifecycle"]
    Selection["SelectionEvents<br/>Selection handling"]
    Persistence["PositionSaveDecision<br/>When and where to save"]
    Furthest["FurthestPositionCapture<br/>Longest published position"]
    Presence["ReaderPresence<br/>Device presence tracking"]
    Fonts["UserFontResources<br/>User font resolution"]
    Colors["PageColorScheme<br/>Paper colours"]
    Dim["NightImageDim<br/>Image dimming"]

    subgraph ChromeSubpackage["chrome"]
        Gesture["GestureClaim<br/>Pointer ownership"]
        Zones["ReaderTapZones<br/>Edge tap layout"]
        Curl["PageCurlOverlay<br/>and related curl files"]
        Pinch["PinchResize"]
        AutoScrollA["AutoScroll"]
        AutoScrollB["AutoScrollControls"]
        SidePane["ReaderSidePane"]
        Footer["Footer components"]
        More["GoToSheet and more sheet"]
        EndpaperNode["Endpaper"]
        Link["ExternalLinkDialog"]
        Predictive["ReaderPredictiveBack"]
        Posture["ReaderFoldPosture"]
        Display["ReaderDisplayMode"]
        Zoom["ImageViewer and ImageZoom"]
        Content["ContentsScreen"]
        Typography["TypographySheet"]
    end

    subgraph AnnotationSubpackage["annotations"]
        AnnotationHost["Annotations"]
        Ribbon["BookmarkRibbon"]
        Palette["HighlightPalette"]
        Note["NoteSheet and note editors"]
        Search["SelectionWebSearch"]
    end

    subgraph FootnoteSubpackage["footnotes"]
        Layout["FootnoteLayout"]
        Resolver["FootnoteResolver"]
        Text["FootnoteText"]
        Vocab["NoteVocabulary"]
    end

    Dictionary["dictionary"]
    Progress["progress"]
    Focus["focus"]

    Root --> Screen
    Screen --> ViewModel
    Screen --> Viewed
    Screen --> Selection
    Screen --> Persistence
    Screen --> Furthest
    Screen --> Presence
    Screen --> Fonts
    Screen --> Colors
    Screen --> Dim
    Root --> ChromeSubpackage
    Root --> AnnotationSubpackage
    Root --> FootnoteSubpackage
    Root --> Dictionary
    Root --> Progress
    Root --> Focus
```

**Diagram sources**
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [ReaderViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1-L200)
- [ViewedNavigator.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ViewedNavigator.kt)
- [SelectionEvents.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/SelectionEvents.kt)
- [PositionSaveDecision.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/PositionSaveDecision.kt)
- [FurthestPositionCapture.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/FurthestPositionCapture.kt)
- [ReaderPresence.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderPresence.kt)
- [UserFontResources.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/UserFontResources.kt)
- [PageColorScheme.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageColorScheme.kt)
- [NightImageDim.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/NightImageDim.kt)

The key structural rule is **ownership**:

- `ReaderViewModel` owns open-book state, progress, pace, chapter position, sync status, annotation state, search state, and reader preference accessors exposed to the screen.
- `ReaderScreen` owns composable configuration such as theme scope, gesture claim state, chrome visibility, focus reading state, and overlay visibility.
- The navigator owns EPUB rendering, pagination, scrolling model, locator computation, and internal pointer gestures.
- The `chrome`, `annotations`, and `footnotes` subpackages own their own visual behaviour; they receive data from the screen or view model rather than owning navigation themselves.

**Section sources**
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [ReaderViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1-L200)

## Core Components

### ReaderScreen composition

`ReaderScreen` composes four cooperating parts:

1. **The publication surface.** A `ViewedNavigator` wraps a Readium EPUB navigator. Its lifetime is tied to the opened book handle, publication, display mode, reflow configuration, and orientation changes.
2. **Reader chrome and gestures.** Gesture claim, tap zones, edge brightness swipe, scroll movement, auto scroll, pinch resize, page curl, and footer are drawn around or above the navigator.
3. **Content overlays.** Selection toolbar, search results, contents list, image viewer, endpaper continuation, translation mark, typography or more sheet, external-link dialog, predictive back animation, fold-posture layout, and focus reading indicators sit above the page without being part of the EPUB flow.
4. **Presentation state.** Reading theme, custom colours, page color scheme, night image dimming, user font resources, and footer metrics resolve on each recomposition.

This design keeps the expensive navigator isolated from frequently changing UI state. When only the footer needs updating, the composition should not rebuild the whole publication. When only user fonts change, the screen should request a new reader configuration instead of tearing down everything unrelated.

**Section sources**
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)

### ReaderViewModel responsibilities

`ReaderViewModel` is where most long-running reader logic belongs. It holds:

- Book identity, book opening parameters, asset retrieval, and publication opening.
- DAO dependencies for reading progress, books, typography, reading modes, and screens.
- Repositories for library, settings, preferences, user fonts, reading pace, downloads, and remote account services.
- Sync and position-coordination objects used during forward, backward, resumption, and cross-device updates.
- Flow-backed state exposed to Compose: ready status, loaded positions, navigation moves, chapter and screen information, footer fields, search queries, selections, notes, sync decisions, and error conditions.

It also decides *when* position saves happen. Saving too often wastes disk I/O; saving too rarely loses the place when the app is killed. `PositionSaveDecision` and `FurthestPositionCapture` split this responsibility so the view model stays readable.

**Section sources**
- [ReaderViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1-L200)

### Navigator lifecycle

`ViewedNavigator` bridges Compose and Readium:

- It creates the navigator factory and publication context before the first frame.
- It forwards size, aspect ratio, reflow, column count, margins, orientation, and zoom configuration.
- It translates navigator position events into reader coordinates and chapters.
- It applies navigator moves for next, previous, page-to-page navigation, table-of-content entry, go-to page, percentage jumps, and search hit navigation.
- It closes underlying WebViews and resources when the reader exits.

**Section sources**
- [ViewedNavigator.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ViewedNavigator.kt)

## Architecture Overview

```mermaid
sequenceDiagram
    participant Screen as "ReaderScreen"
    participant VM as "ReaderViewModel"
    participant Navigator as "Readium EpubNavigator"
    participant Selection as "SelectionEvents"
    participant Persistence as "PositionSaveDecision and FurthestPositionCapture"
    participant DB as "data/db"
    participant Sync as "PositionSyncCoordinator"

    Screen->>VM: Open publication
    VM->>VM: Await preferences and publication
    VM-->>Screen: Ready state
    Screen->>Navigator: Create and configure navigator
    Navigator->>VM: Publish position and move events
    VM->>DB: Write selected locations and progress
    VM->>Sync: Publish position updates if enabled
    Screen->>Screen: Render chrome, footer, overlays
    Screen->>Navigator: Apply page turns, scrolling, pinch, curl
    Navigator-->>Screen: New locator and chapter data
    Screen->>Persistence: Decide whether to write position again
    Persistence-->>DB: Persist furthest and current position
```

**Diagram sources**
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [ReaderViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1-L200)
- [ViewedNavigator.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ViewedNavigator.kt)
- [SelectionEvents.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/SelectionEvents.kt)
- [PositionSaveDecision.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/PositionSaveDimension.kt)
- [FurthestPositionCapture.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/FurthestPositionCapture.kt)

## Detailed Component Analysis

### EPUB rendering and navigation

EPUB rendering is delegated to Readium, but reader-specific behaviour lives on three levels:

1. **Configuration level.** `ViewedNavigator` receives reflow options, columns, margins, width mode, orientation, and fixed-layout flags. These determine whether the navigator renders scrollable text or discrete pages.
2. **Navigation level.** Taps, volume keys, keyboard input, predictive back, side pane entries, go-to page, percentage jumps, and search hits become navigator moves. `PositionSaveDecision` determines which moves are significant enough to persist.
3. **Interaction level.** Gesture claim, tap zones, scroll edge turning, page curl, and pinch resize decide what touches do while the page is visible.

```mermaid
flowchart TD
    Touch["User touch"]
    GestureClaim["GestureClaim"]
    TapZone["ReaderTapZones"]
    Curl["PageCurlOverlay"]
    Pinch["PinchResize"]
    Edge["ScrollEdgeTurner"]
    NavigatorCall["NavigatorMove"]

    Touch --> GestureClaim
    GestureClaim -->|"Ownership claimed"| Consumer["Feature handler"]
    GestureClaim -->|"No owner"| TapZone
    TapZone -->|"Top or bottom half"| Curl
    TapZone -->|"Outside zones"| Edge
    Curl -->|"Swipe committed"| NavigatorCall
    Pinch -->|"Scale changed"| NavigatorCall
    Edge -->|"Chapter boundary"| NavigatorCall
    Consumer --> NavigatorCall
```

**Diagram sources**
- [GestureClaim.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GestureClaim.kt)
- [ReaderTapZones.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderTapZones.kt)
- [AutoScroll.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/AutoScroll.kt)
- [AutoScrollControls.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/AutoScrollControls.kt)
- [Endpaper.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/Endpaper.kt)
- [PageTurnStyle ADR:15-120](file://docs/adr/0025-page-turn-styles.md#L15-L120)

#### Page turns

Three page-turn behaviours exist under `pageTurnAnimation`:

- **Lift:** the finishing page lifts off the stack.
- **Slide:** both pages travel together like a Readium slide.
- **None:** the next page appears without motion.

Electronic-paper panels and disabled system animations can override the user's choice to None where drawing a photograph would produce visible trails. The choice affects not only animated turns but also drag curling, smooth scrolling speed, and endpaper motion.

**Section sources**
- [PageTurnStyle ADR:1-200](file://docs/adr/0025-page-turn-styles.md#L1-L200)

#### Auto-scroll

Auto-scroll has two distinct pieces:

- `AutoScroll` manages whether scrolled reading is running, paused, how fast the page advances, and when it should stop on the next or previous page boundary.
- `AutoScrollControls` draws a pill that persists only while the controls are active, fades after user activity, stops during accessibility timeouts, steps aside for jump-back and catch-up offers, and shows play/pause plus slower/faster/stop controls.

Pausing is now a true state rather than an accidental consequence of chrome visibility. A page tap can pause, but unpause still requires an explicit action unless the reader had not intentionally paused.

**Section sources**
- [AutoScroll.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/AutoScroll.kt)
- [AutoScrollControls.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/AutoScrollControls.kt)
- [Auto Scroll Controls ADR:1-93](file://docs/adr/0040-auto-scroll-controls.md#L1-L93)

#### Pinch resize, page curl, and fixed layout

Pinch resize, page curl, and fixed layout share one interaction rule: they operate on reflowable paginated pages. Fixed-layout books and scrolled reading use different gesture semantics, because a user expects to drag around a fixed illustration rather than turn discrete pages.

Page curl is implemented as a mesh over a captured bitmap of the departing page. The geometry follows a cylinder whose radius widens as the turn opens and narrows as it closes. Release commits past roughly 40% of the page width or on a fling toward the next page.

**Section sources**
- [PageTurnStyle ADR:120-230](file://docs/adr/0025-page-turn-styles.md#L120-L230)

#### Chrome paints on the page

ADR 31 explains why reader chrome is not layered over the application theme by default: a definition sheet on a sepia page looked white because it inherited the Material surface. The reader's colour scheme now derives from the page so surfaces, ink, accents, tint, and scrim roles stay coordinated. Custom themes must still meet minimum contrast rules, otherwise raised chrome degrades gracefully.

This matters for debugging colour problems. If a sheet is wrong, check three things first:

1. Which theme scope owns the sheet.
2. Whether the sheet uses reading colour roles or hardcoded values.
3. Whether dynamic wallpaper colour was ignored inside the reader by design.

**Section sources**
- [Reader Chrome Painted on Page ADR:1-200](file://docs/adr/0031-the-readers-chrome-is-painted-on-the-page.md#L1-L200)

### Focus reading

Focus reading isolates a sentence or short passage for reading practice. The relevant controller and state come from `reader.focus`, while `ReaderViewModel` integrates it with book progress, translation, vocabulary lookup, and presentation state.

Focus reading changes what the reader expects:

- Navigation becomes sentence-aware.
- The reader may want translation or vocabulary feedback attached to the focused unit.
- Existing page-turn and footnote layers must not obscure the active focus range.
- Exit and resume should return to normal reading without losing the original selection.

Because focus interacts with selection, translation, and reading progress, its state belongs near those concerns and should be cleared when focus ends, the book closes, or navigation leaves the intended segment.

**Section sources**
- [ReaderViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1-L200)

### Reader chrome and controls

The chrome subpackage contains nearly all user-facing reader chrome. A useful classification is:

| Group | Example files | Purpose |
|---|---|---|
| Pointer ownership | `GestureClaim.kt` | Claims touch so a reader feature cancels native web-view gestures. |
| Zone handling | `ReaderTapZones.kt` | Assigns top/bottom edges and optional side regions to actions. |
| Movement | `ScrollMovement.kt`, `ScrollEdgeTurner.kt` | Vertical scroll boundaries, chapter turning, and edge drag decisions. |
| Automatic advance | `AutoScroll.kt`, `AutoScrollControls.kt` | Speed, pause, hide/show timing, and pill controls. |
| Page transformation | `PageCurlOverlay.kt`, `PageTurnEffect.kt`, `PinchResize.kt` | Lift, curl geometry, scale, and release commitment. |
| Device presentation | `ReaderDisplayMode.kt`, `ReaderFoldPosture.kt`, `ReaderPredictiveBack.kt` | Orientation, fold posture, and back-gesture preview. |
| Sheets and overlays | `GoToSheet.kt`, `ContentsScreen.kt`, `TypographySheet.kt`, `ReaderSidePane.kt` | Settings, contents, search, and side-panel overlays. |
| Footer | `FooterMetrics.kt`, `FooterDeviceState.kt`, `FooterNote.kt` | Pages, chapter countdown, footer slot placement, and right-side slot. |
| Notes in page chrome | `FootnoteCard.kt`, `TranslatedPageMark.kt`, `Endpaper.kt` | Footnote anchor cards, translation marks, and endpaper continuation. |
| Images | `ImageViewer.kt`, `ImageZoom.kt` | Full-screen image inspection outside page chrome. |
| External navigation | `ExternalLinkDialog.kt` | Confirmation before leaving the reader. |

#### Brightness edge swipe

The edge brightness swipe reads a narrow vertical strip along one configured edge. On the first event past the touch slop, it decides between brightness change and existing page interactions. A confirmed brightness swipe is consumed until all fingers lift, updated per frame for preview stability, saved on lift, and kept out of the synced settings because it is a device property.

Its implementation deliberately avoids Readium `InputListener` and avoids saving per frame. The window brightness update follows Android's own change policy, and extra dimming uses a weighted average of recent frames rather than every single value.

**Section sources**
- [Brightness at the Edge ADR:1-106](file://docs/adr/0064-brightness-on-the-edge.md#L1-L106)

#### Footer counting

Two ADRs define the footer's page counting story:

- ADR 29 chose a stable **Readium position** as the meaning of a page in the footer, so numbers do not move with font size or rotation.
- ADR 36 changed the *display* to screens in paginated reflow reading, because a position number stayed unchanged for several turns and felt broken to readers.

The practical consequence for developers is that the footer prints screenfuls while stable positions remain the canonical coordinate everywhere else, including scrubber, search, footnotes, annotations, and sync locators. Measuring screens requires document measurement, which is incomplete while layouts are still arriving. That is why unmeasured books briefly show no footer count rather than stale counts.

**Section sources**
- [Footer Page Count ADR:1-146](file://docs/adr/0029-what-a-page-is-in-the-footer.md#L1-L146)
- [Footer Counts Screens ADR:1-199](file://docs/adr/0036-the-footer-counts-screens.md#L1-L199)

#### More sheet and side pane

The side pane hosts quick navigation targets. The “more” sheet groups actions that do not fit the primary rows — advanced options, sync choices, search, Go to page, and similar features. Both are overlay UI, so they must not consume the same touch as page curl, pinch resize, selection handles, or image zoom. `GestureClaim` is therefore the correct place to test whether a feature wants exclusive control over the reader's pointer loop.

**Section sources**
- [ReaderSidePane.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderSidePane.kt)
- [GestureClaim.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GestureClaim.kt)

### Annotations, highlights, and notes

The `annotations` subpackage owns selection-driven reader writing. Highlights are geometric regions; notes are markdown-enabled content attached to a selection; bookmarks use a ribbon marker; palettes manage available highlight styles; and smart text actions attach dictionary, web search, translation, and sharing behaviour to the same selection.

`Annotations.kt` is the host that knows which selections exist and how to draw highlight boxes on top of the navigator output. `HighlightPalette.kt` provides the style and tint data. `NoteSheet.kt`, `NoteFormatting.kt`, `NoteMarkdown.kt`, `NoteRendering.kt`, and `NoteText.kt` divide the editor between state, format conversion, rich rendering, and plain text storage.

Highlights and notes should persist with:

- The target book identity.
- A stable EPUB locator or equivalent anchor.
- A clear selection boundary.
- Note metadata and modification time.
- Synchronization scope decided by the annotation service.

**Section sources**
- [Annotations.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/Annotations.kt)
- [NoteSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/NoteSheet.kt)
- [HighlightPalette.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/annotations/HighlightPalette.kt)

### Footnotes and inline links

Footnotes have two stages:

1. **Discovery.** `FootnoteResolver` scans the visible location and nearby reference points to locate footnote targets.
2. **Presentation.** `FootnoteLayout` measures footnote content and places it below the active anchor, while `FootnoteText` renders its contents and links back to the source.

Inline links inside EPUBs normally navigate within the publication. External links should leave `ExternalLinkDialog` to confirm intent, because leaving the reader breaks immersion and can confuse a reader expecting everything to stay inside the book.

Note that inline link behavior here is separate from footnote anchors. Inline EPUB links are handled by the navigator's resource navigation; footnote anchors are resolved by the reader's footnote subsystem when the UI asks for notes at the current locator.

**Section sources**
- [FootnoteLayout.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteLayout.kt)
- [FootnoteText.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/footnotes/FootnoteText.kt)
- [ExternalLinkDialog.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ExternalLinkDialog.kt)

### Search

Search is owned by `ContentsScreen` and the navigation move pipeline. A query is transformed into search hits, and hitting a result navigates the navigator without replacing it. The search UI remains reader-themed because it is reader chrome, not book content.

The important contract to preserve is that search results are backed by stable positions or anchors. A search match should survive font changes and reader restart, so matching depends on publication structure rather than on transient screen layout.

**Section sources**
- [ContentsScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ContentsScreen.kt)

### User fonts, themes, and colors

User fonts are resolved through `UserFontResources`, which maps reader typography configuration to actual typefaces installed by the user. This decouples preferences from platform font assets and allows custom fonts to participate in book typography, fallback chains, and preview without rebuilding reader logic.

Themes and colours are layered in three steps:

| Step | Layer | Input | Output |
|---|---|---|---|
| 1 | `ReaderTheme` | Preset or custom swatch | Paper colour, foreground, darkness, warmth, and dim flag. |
| 2 | Colour scheme | Light and dark base palettes and page state | `ColorScheme` with surfaces derived from the page and accents copied conservatively. |
| 3 | Reading chrome | Scheme and current lightness | Page-scoped theme used by footnote cards, notes, drawers, sheets, HUDs, and dialogs. |

Custom theme colours are allowed but constrained. A custom pair cannot make the top bar or dialog unreadable. `ReadingColorScheme` falls back towards high-contrast chrome ink or pure black/white when a user colour fails WCAG checks, and raises containers only when stepping toward the opposite luminance pole preserves legibility.

Night themes now remember brightness per slot: day, dark, and night. Extra dim is visible in both the slider UI and HUD. Embedded images are dimmed by injected CSS in dark and night slots, except when the reader taps into the full-screen image viewer.

```mermaid
flowchart LR
    Theme["ReaderTheme preset or custom"] --> Scheme["ReadingColorScheme"]
    Scheme --> Surface["Surface roles from page"]
    Scheme --> Ink["Foreground roles from page or contrast-safe ink"]
    Scheme --> Accent["Accent roles from base palette"]
    Surface --> ReaderChrome["Reader chrome and UI layers"]
    Ink --> ReaderChrome
    Accent --> ReaderChrome
```

**Diagram sources**
- [PageColorScheme.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageColorScheme.kt)
- [Reader Chrome Painted on Page ADR:40-120](file://docs/adr/0031-the-readers-chrome-is-painted-on-the-page.md#L40-L120)
- [Custom Theme Colours ADR:1-66](file://docs/adr/0078-custom-reading-theme-colors.md#L1-L66)
- [Warm Night Themes ADR:1-51](file://docs/adr/0069-warm-night-reading-themes.md#L1-L51)
- [Night Brightness and Image Dimming ADR:1-114](file://docs/adr/0082-night-reading-brightness-and-image-dimming.md#L1-L114)

**Section sources**
- [UserFontResources.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/UserFontResources.kt)
- [PageColorScheme.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageColorScheme.kt)
- [NightImageDim.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/NightImageDim.kt)

### Predictive back, fold posture, and presence

`ReaderPredictiveBack` participates in system back previews, usually shrinking the page or revealing chrome gradually rather than popping immediately. This is important because the reader is frequently at the top of the navigation stack.

`ReaderFoldPosture` adjusts layout when a hinge or fold changes the usable width. Foldables should use the larger continuous surface when possible, keep chrome usable, and avoid breaking page curl or multi-column reading.

`ReaderPresence` tracks whether the reader window or the host process is active and responsible for book-level presence reporting. This affects statistics and companion synchronization without requiring constant polling.

**Section sources**
- [ReaderPredictiveBack.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderPredictiveBack.kt)
- [ReaderFoldPosture.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderFoldPosture.kt)
- [ReaderPresence.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderPresence.kt)

## Dependency Analysis

```mermaid
graph LR
    Screen["ReaderScreen"]
    VM["ReaderViewModel"]
    Nav["ViewedNavigator"]
    Sel["SelectionEvents"]
    Pos["PositionSaveDecision"]
    Fur["FurthestPositionCapture"]
    Prefs["ReaderPreferencesRepository"]
    ProgressDAO["ReadingProgressDao"]
    FontRepo["UserFontRepository"]
    Color["PageColorScheme"]
    Dim["NightImageDim"]
    Chrome["chrome subpackage"]
    Annotations["annotations subpackage"]
    Footnotes["footnotes subpackage"]

    Screen --> VM
    Screen --> Chrome
    Screen --> Annotations
    Screen --> Footnotes
    VM --> Nav
    VM --> Prefs
    VM --> ProgressDAO
    VM --> FontRepo
    Screen --> Color
    Screen --> Dim
    Screen --> Sel
    Sel --> Pos
    Pos --> ProgressDAO
    VM --> Fur
    Chrome --> Color
    Annotations --> Prefs
    Footnotes --> VM
```

**Diagram sources**
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [ReaderViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1-L200)
- [PositionSaveDecision.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/PositionSaveDecision.kt)
- [FurthestPositionCapture.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/FurthestPositionCapture.kt)

The most important dependency to respect is **directionality**. UI calls should request state changes; repositories and DAOs should not call back into composables. Navigator listeners should convert low-level navigation events into domain-level reader events that the view model understands. This keeps testing easier and prevents recomposition loops when a repository mutation triggers a recomposition that calls the same repository again.

### Reading-state flow to persistence

```mermaid
stateDiagram-v2
    [*] --> Reading
    Reading --> Turned : "Navigator reports locator"
    Turning --> Deciding : "Selection, closing, or time"
    Deciding --> Saved : "Save needed"
    Deciding --> Skipped : "Duplicate or too soon"
    Saved --> Reading
    Skipped --> Reading
    Saving --> Persisted : "DAO write"
    Persisted --> SyncReady : "Coordinator publishes"
    SyncReady --> Reading
```

**Diagram sources**
- [SelectionEvents.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/SelectionEvents.kt)
- [PositionSaveDecision.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/PositionSaveDecision.kt)
- [FurthestPositionCapture.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/FurthestPositionCapture.kt)

Current position, furthest published position, session clock, chapter position, and progress all ultimately reach `data/db`. The sync layer is invoked separately through `PositionSyncCoordinator` and `ReadingPositionPublisher`, because local persistence must always work even when network sync is unavailable.

## Performance Considerations

The reader is one of the heaviest Compose trees in the app. Good performance comes from keeping expensive objects isolated and recompositions localized.

### Use Compose trace markers

Mark reader-heavy operations so traces identify them clearly:

- **Publication setup.** Mark publication opening, WebView initialization, style injection, and user-font loading.
- **First layout.** Measure the first reliable page count and measure retry, not every page draw.
- **Location changes.** Mark position-to-chapter mapping, footer measurement, and footnote resolution.
- **Annotations.** Mark highlight calculation and note rendering.
- **Persistence.** Mark batched DAO writes so profiler events can be matched to user actions.
- **Sync.** Mark coordinator coordination and publisher broadcasts.

Profiler snapshots should start from opening the reader, include at least ten page turns, capture one selection, one footnote, and one settings change, then stop. Look for:

- Recompositions triggered inside the navigator scope when only chrome changed.
- Repeated document width measurements before layout settled.
- Multiple synchronous DAO writes for the same location.
- Frequent user-font resolution caused by unstable font values.
- Unbounded collections created during redraw.
- Long initial layout blocking the first frame.

### Avoid unnecessary recompositions

- Keep navigator state in stable objects observed outside frequently changing chrome blocks.
- Derive footer metrics and page color scheme in scopes that only depend on typography, dimensions, and theme.
- Keep gesture states and chrome visibility in small scopes so opening the chrome does not trigger full page relayout unless the platform demands it.
- Do not create new lambdas or collection builders inside render paths used every frame.

### Be careful with image and WebView work

Full-screen image viewing bypasses night-image dimming, but normal embedded images still benefit from CSS dimming in dark and night slots. Measuring image dimension should happen lazily, and heavy image decoding should avoid triggering during a page turn.

### Battery and I/O discipline

Persistence should be coalesced. Writing on every single locator event is unnecessary when a turn settles and the position has already changed. Similarly, syncing should broadcast a consolidated update rather than one message per frame.

[No sources needed since this section provides general guidance based on the reader's architecture]

## Troubleshooting Guide

### JVM method-size limits around ReaderScreen

`ReaderScreen` is large by design, because it wires the publication, chrome, overlays, fonts, colours, and persistence. A compile-time limit near the JVM method size ceiling is likely caused by:

- Creating multiple nested anonymous lambda factories.
- Placing all chrome branches inside a single function body.
- Defining inline classes or object graphs inside composables.
- Including debug logging or large string literals.
- Adding many conditional composition blocks without extracting helper composables.

Split the screen into smaller named composables and move builder-style parameter construction into dedicated constructors or view-model state.

**Section sources**
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)

### Incorrect footer screen counting

If the footer count is stuck, jumping backwards, or showing stale pages after rotation or font changes, check:

- Whether the document has finished laying out.
- Whether width samples were taken only after two consecutive measurements agree.
- Whether measurement shape changed between rotations or display sizes.
- Whether the book is fixed layout, which uses exact resources rather than estimates.
- Whether the reader switched to scrolled mode, in which the footer moves into the chrome.

Also check whether you are confusing **screen count** (footer display) with **stable position** (locator, scrubber, sync, and search anchor).

**Section sources**
- [Footer Page Count ADR:80-146](file://docs/adr/0029-what-a-page-is-in-the-footer.md#L80-L146)
- [Footer Counts Screens ADR:60-160](file://docs/adr/0036-the-footer-counts-screens.md#L60-L160)

### Night image dimming surprises

Bright illustrations can look correct on a light page, then flash when the reader switches to night mode. Verify:

- The current theme slot is actually treated as dark or night.
- Night image dimming is enabled by default.
- The element is an EPUB image target, not a decorative or embedded SVG nested inside another SVG.
- The reader is using the page view, not the full-screen `ImageViewer`, which intentionally disables the filter.
- The user has disabled night image dimming.
- E-ink mode bypasses software dimming by design.

**Section sources**
- [Night Brightness and Image Dimming ADR:60-114](file://docs/adr/0082-night-reading-brightness-and-image-dimming.md#L60-L114)

### Brightness swipe steals or misses input

If the reader thinks every edge drag changes brightness when no change occurred, or if brightness does not change, verify:

- The edge switch is not Off.
- The book is reflowable and paginated.
- No selection, pinch, picture viewer, or chrome is blocking input.
- The drag started straight and was at least twice as steep as horizontal.
- The touch was not held long enough to become a long press.
- The user is following system brightness on a device whose scale is not 0–255.

**Section sources**
- [Brightness at the Edge ADR:1-106](file://docs/adr/0064-brightness-on-the-edge.md#L1-L106)

### Gesture conflict between chrome and page

If a menu opens while the reader expected page curl, or if a pinch accidentally resized the page, the issue is usually one of:

- Gesture ownership claimed too late.
- Overlapping gesture scopes receiving the same pointer events.
- A feature composing gesture handlers at the wrong tree depth.
- A modal or bottom sheet not clearing pointer consumption on dismissal.

Start by inspecting `GestureClaim` usage and confirming the component consumes the Initial pointer pass only when it actually claims the event.

**Section sources**
- [GestureClaim.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GestureClaim.kt)

### Position not saved correctly

If furthest position lags behind actual progress, check:

- Whether a turn completed or selection was explicitly committed.
- Whether `PositionSaveDecision` rejected a redundant save.
- Whether the locator is valid.
- Whether the book was closed cleanly.
- Whether DAO insertion failed silently.
- Whether sync overrides appeared later and confused the local last-written position.

Use profiler traces paired with explicit log lines only during debugging. Production logging should not mask a genuine write problem.

**Section sources**
- [PositionSaveDecision.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/PositionSaveDecision.kt)
- [FurthestPositionCapture.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/FurthestPositionCapture.kt)
- [ReaderViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L1-L200)

## Conclusion

`ReaderScreen` is the parent page that brings together a Readium EPUB renderer, reader chrome, overlays, and persistence. The clearest mental model is:

- **Renderer** = Readium navigator.
- **Reader screen** = composition, gesture ownership, theme, fonts, overlay state.
- **Reader view model** = book state, navigator events, chapter/progress state, persistence, and sync coordination.
- **Subpackages** = focused feature areas for annotations, footnotes, dictionaries, chrome controls, and focus reading.

Most reader bugs are not about one file; they are about the handoff between these layers. Gesture ownership should be explicit. Theme and colour layers should be traced through `ReadingColorScheme`. Footer counts should distinguish measured screens from stable positions. Persistence decisions should separate frequent locator events from meaningful save boundaries.

For future changes, ask who owns the state, which layer performs the action, and whether the resulting change will cause a navigator rebuild, a compositor redraw, a schema write, or a sync message. Every one of those has a different cost.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Feature map to detailed sub-pages

| Reader feature | Where it lives | Related rationale |
|---|---|---|
| EPUB rendering & navigation | `ViewedNavigator.kt`, `PositionSaveDecision.kt`, `NavigatorMoves` files | Readium owns rendering; reader owns navigation policy. |
| Page turns & gestures | `chrome/*` curl, drag, pinch, zone, and scroll files | ADR 25 defines style, e-ink, and drag policies. |
| Focus reading | `focus` package plus `ReaderViewModel` integration | Sentence/paragraph isolation with progress and translation support. |
| Reader chrome & controls | `reader/chrome` package | Brightness swipe, tap zones, autoscroll, side pane, HUD, more sheet. |
| Annotations, highlights, notes | `reader/annotations` package | Selection geometry, note storage, and palette management. |
| Footnotes & inline links | `reader/footnotes` and `ExternalLinkDialog` | Anchor resolution and safe external navigation. |
| Search | `chrome/ContentsScreen.kt` and navigator moves | Query-to-hit navigation with stable anchors. |
| User fonts, themes, colours | `UserFontResources.kt`, `PageColorScheme.kt`, ADR 31/69/78/82 | Page-scoped `ColorScheme`, presets, custom hex, night brightness, image dimming. |
| Reading state persistence | `PositionSaveDecision.kt`, `FurthestPositionCapture.kt`, `ReaderViewModel.kt` | Local DAO writes plus optional sync. |

### ADR index for reading behaviour

- Page-turn styles and drag curl: [0025-page-turn-styles.md](file://docs/adr/0025-page-turn-styles.md)
- Footer page meaning: [0029-what-a-page-is-in-the-footer.md](file://docs/adr/0029-what-a-page-is-in-the-footer.md)
- Footer counts screens: [0036-the-footer-counts-screens.md](file://docs/adr/0036-the-footer-counts-screens.md)
- Reader chrome painted on the page: [0031-the-readers-chrome-is-painted-on-the-page.md](file://docs/adr/0031-the-readers-chrome-is-painted-on-the-page.md)
- Brightness on the edge: [0064-brightness-on-the-edge.md](file://docs/adr/0064-brightness-on-the-edge.md)
- Warm night reading themes: [0069-warm-night-reading-themes.md](file://docs/adr/0069-warm-night-reading-themes.md)
- Auto-scroll controls: [0040-auto-scroll-controls.md](file://docs/adr/0040-auto-scroll-controls.md)
- Custom reading theme colours: [0078-custom-reading-theme-colors.md](file://docs/adr/0078-custom-reading-theme-colors.md)
- Night brightness and image dimming: [0082-night-reading-brightness-and-image-dimming.md](file://docs/adr/0082-night-reading-brightness-and-image-dimming.md)

These documents record the reasoning behind page turns, footer numbering, colour scoping, edge brightness, night palettes, autoscroll placement, and custom theme safety. They should be read before changing any visible reading behaviour, because the apparent bug is often the preserved consequence of an earlier decision.

[No sources needed since this appendix lists ADRs without analysing code]