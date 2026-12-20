# Reader Chrome & Controls

<cite>
**Referenced Files in This Document **
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [FocusReadingOverlay.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt)
- [FocusReadingHud.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingHud.kt)
- [FocusReadAloudHud.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadAloudHud.kt)
- [BrightnessSwipe.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/BrightnessSwipe.kt)
- [ReaderTapZones.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderTapZones.kt)
- [GestureClaim.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GestureClaim.kt)
- [ReaderFoldPosture.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderFoldPosture.kt)
- [ReaderPredictiveBack.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderPredictiveBack.kt)
- [ReaderSidePane.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderSidePane.kt)
- [Endpaper.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/Endpaper.kt)
- [ExternalLinkDialog.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ExternalLinkDialog.kt)
- [FontSizeHud.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FontSizeHud.kt)
- [ReaderMoreSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderMoreSheet.kt)
- [ReaderPresence.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderPresence.kt)
- [0063-reader-scrolling-controls-live-in-overflow.md](file://docs/adr/0063-reader-scrolling-controls-live-in-overflow.md)
- [0064-brightness-on-the-edge.md](file://docs/adr/0064-brightness-on-the-edge.md)
- [0061-the-night-palette-is-the-night-picture.md](file://docs/adr/0061-the-night-palette-is-the-night-picture.md)
- [0031-the-readers-chrome-is-painted-on-the-page.md](file://docs/adr/0031-the-readers-chrome-is-painted-on-the-page.md)
- [0009-tap-zone-customization.md](file://docs/adr/0009-tap-zone-customization.md)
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
This document explains how Liseur composes transient UI on top of the reader's render surface. The chrome layer is not a separate window; it is drawn by Compose on top of the page, so gestures and visibility are resolved around a single canvas. The main composition lives in `ReaderScreen.kt`, which wires overlays together and resolves ownership of touches. Individual overlays each own one concern: brightness swipe, tap zones, side pane, the more sheet exposing reading actions, font-size HUD, endpaper view, external link confirmation dialog, predictive back handling, and fold-posture adaptation. A shared presence counter lets the rest of the app know whether any book is visible.

The design rationale for these behaviours is recorded in several architecture decision records (ADRs), cross-referenced at the end.

[No sources needed since this section summarizes without analyzing specific files]

## Project Structure
The chrome and controls layer is organised around a single composing screen (`ReaderScreen.kt`) plus small feature-owned overlays in the `chrome` package and focused-reading composables in the `focus` package. Overlays register listeners rather than hijacking input globally; the screen coordinates their lifetime. The Focus Reading HUD is rendered as part of the same overlay stack but has its own short-circuit branch that swaps the bottom pill content when Focus Reading follows Read aloud.

```mermaid
graph TB
    RS["ReaderScreen<br/>composes and owns touch lifetime"] --> FTZ["FocusReadingOverlay"]
    RS --> BS["BrightnessSwipe<br/>edge strip math"]
    RS --> RTZ["ReaderTapZones<br/>zone shape + action resolution"]
    RS --> RSP["ReaderSidePane"]
    RS --> RMS["ReaderMoreSheet"]
    RS --> FH["FontSizeHud"]
    RS --> EP["Endpaper"]
    RS --> ELD["ExternalLinkDialog"]
    RS --> RPB["ReaderPredictiveBack"]
    RS --> RFP["ReaderFoldPosture"]
    RS --> RP["ReaderPresence"]
    FTZ --> FRH["FocusReadingHud<br/>top bar + bottom pill"]
    FRH --> FRP["FocusReadAloudHud<br/>voice-only pill"]
    RTZ --> GC["GestureClaim<br/>conflict owner"]
```

**Diagram sources **
- [ReaderScreen.kt:532-605](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L532-L605)
- [FocusReadingHud.kt:261-370](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingHud.kt#L261-L370)
- [FocusReadAloudHud.kt:34-79](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadAloudHud.kt#L34-L79)
- [ReaderTapZones.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderTapZones.kt#L60-L120)
- [GestureClaim.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GestureClaim.kt)
- [BrightnessSwipe.kt:1-105](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/BrightnessSwipe.kt#L1-L105)
- [ReaderPresence.kt:1-31](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderPresence.kt#L1-L31)

**Section sources**
- [ReaderScreen.kt:249-297](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L249-L297)

## Core Components
The chrome layer has a consistent contract for every overlay: it receives state from the parent, registers its listeners only while relevant, and returns control promptly when the owning gesture lifts.

- `ReaderTapZones` — declares the tap geometry, answers what a tap does, and delegates page turns to the navigator so effects run. It is a Compose `InputListener`.
- `BrightnessSwipe` — pure Kotlin arithmetic deciding whether an edge drag is a brightness gesture, how much brightness to report per pixel, and smoothing.
- `ReaderSidePane` — renders the collapsible side pane based on window width and fold posture.
- `ReaderMoreSheet` — full-screen-style menu exposing reading actions once the chrome is shown.
- `FontSizeHud` — transient indicator when the font size changes.
- `Endpaper` — the preface/back matter view, which is deliberately chrome-free but still scrolls under its own logic.
- `ExternalLinkDialog` — confirms opening links outside the reader.
- `ReaderPredictiveBack` — participates in Android 13+ predictive back.
- `ReaderFoldPosture` — flattens posture into Flat / Tabletop so the compositor can reflow layouts.
- `FocusReadingOverlay` — dims the page and centres one sentence with the reader's theme and typography, including bilingual highlighting via `focusDisplayText`.
- `FocusReadingHud` — top progress header plus a bottom pill that holds mode selection, auto-advance speed controls, or a voice-only pill.
- `FocusReadAloudPill` — voice-only bottom pill used by both the read-aloud flow and the normal mode-segmented row; exposes `FocusPlayPauseButton` and `FocusControlButton` for reuse.
- `GestureClaim` — a small serialised owner registry used by the page gesture pipeline; whichever entry wins gets the touch until lift.
- `ReaderPresence` — an atomic counter tracking how many books are on screen.

Ownership and conflict resolution work like this: a new pointer event increments a serial counter, creates a `GestureClaim` entry, and probes under the finger. Overlays such as pinch resize, image viewer, notes, and the page-turn drag each claim or refuse during that window. The first entity whose condition matches claims ownership; subsequent handlers bail out. Lift clears the owner. Brightness swipes bypass the probe and declare themselves first using `inStrip` and `claims`, so they win before the page tries to interpret sideways motion. Taps pass through `actionAt` against the computed layout, then resolve to chrome reveal, inert, or turn.

**Section sources**
- [ReaderScreen.kt:4500-4720](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4500-L4720)
- [ReaderTapZones.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderTapZones.kt#L1-L200)
- [BrightnessSwipe.kt:1-105](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/BrightnessSwipe.kt#L1-L105)
- [ReaderPresence.kt:1-31](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderPresence.kt#L1-L31)

## Architecture Overview
Overlays are owned by `ReaderScreen` and composed above the renderer. They do not install global touch interceptors; instead the screen decides ownership of each pointer event and forwards taps through `ReaderTapZones`. Posture, predictive back, and presence are observed through lifecycle-aware composables so they survive orientation and fold transitions.

```mermaid
sequenceDiagram
    participant User as "User Touch"
    participant Screen as "ReaderScreen"
    participant Claim as "GestureClaim"
    participant Zones as "ReaderTapZones"
    participant Bright as "BrightnessSwipe"
    participant Page as "Page Renderer"

    User->>Screen: Pointer down
    Screen->>Claim: begin(serial)
    Screen->>Bright: inStrip(edge, x, y, w, h)
    Bright-->>Screen: yes / no
    alt edge candidate
        Screen->>Claim: undecided(now)
        Screen->>Bright: claims(dx, dy, elapsed, longPress)
        Bright-->>Screen: true -> start brightness swipe
    else normal hit
        Screen->>Zones: actionAt(x,y,w,h,density,scrolling,layout)
        Zones-->>Screen: Chrome | Inert | Turn
    end
    Screen-->>User: commit / forward / consume
    User->>Screen: Pointer up
    Screen->>Claim: close() / clear owner
    Screen-->>Page: release gestures
```

**Diagram sources **
- [ReaderScreen.kt:4500-4720](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4500-L4720)
- [ReaderTapZones.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderTapZones.kt#L60-L120)
- [BrightnessSwipe.kt:45-105](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/BrightnessSwipe.kt#L45-L105)
- [GestureClaim.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GestureClaim.kt)

## Detailed Component Analysis

### ReaderTapZones — zone shapes and gesture-resolution contract
`ReaderTapZones` holds the authoritative shape of the page. `zoneAt` reports chrome, back, or forward. `actionAt` applies `TapLayout`: both sides turning, one side only, or neither, including the split-top-back/split-bottom-forward variant. For scrolling books the whole page becomes chrome because there is nothing to turn. Both fractions and chrome ceilings in dp keep behaviour useful from a phone to a tablet.

The class exposes `onTap`, which guards against pinches, closes chrome if it is showing, and returns the appropriate navigation callback. Because the same `actionAt` is called from the reading page, the endpaper, and settings previews, all three agree on where a tap lands.

```mermaid
classDiagram
    class ReaderTapZones {
        -navigator OverflowableNavigator
        -isChromeVisible () bool
        -isScrolling () bool
        -layout () TapLayout
        -isPinching () bool
        -onTurnPage(forward) void
        -onShowChrome() void
        -onHideChrome() void
        +onTap(event) bool
        +actionAt(x,y,w,h,density,scrolling,layout) Action
        +zoneAt(x,y,w,h,density,scrolling,sideWidth) Zone
    }
    class Action {
        <<sealed interface>>
    }
    class Chrome
    class Inert
    class Turn {
        +forward bool
    }
    Action <|-- Chrome
    Action <|-- Inert
    Action <|-- Turn
```

**Diagram sources **
- [ReaderTapZones.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderTapZones.kt#L60-L200)

**Section sources**
- [ReaderTapZones.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderTapZones.kt#L1-L200)

### GestureClaim — conflict owner resolution
`GestureClaim` is a compact owner registry keyed by a serial pointer number. On a fresh touch, `ReaderScreen` calls `begin`, marking the point as undecided for a short budget. Probes then attempt to take ownership; the first taker wins and the rest observe a refused state. `undecided` keeps a rising window so a running resize can be lost if it took too long. Lift closes the entry. This gives the overlay system a single place to answer "who owns this touch?".

```mermaid
flowchart TD
    Start(["Pointer down"]) --> Begin["claim.begin(startedAt)"]
    Begin --> Probe{"Probe under finger"}
    Probe -->|owner takes| Held["Owner holds until lift"]
    Probe -->|no owner| Decide["Touch remains unowned"]
    Held --> Up(["Pointer up"])
    Decide --> Up
    Up --> Clear["claim.close(), remove entry"]
    Clear --> End(["Return to idle"])
```

**Diagram sources **
- [GestureClaim.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GestureClaim.kt)
- [ReaderScreen.kt:4500-4720](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4500-L4720)

**Section sources**
- [GestureClaim.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GestureClaim.kt)
- [ReaderScreen.kt:4500-4720](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4500-L4720)

### BrightnessSwipe — edge detection, clamping, and smoothing
`BrightnessSwipe.inStrip` narrows the sensitive band to a fraction of page width bounded between 32 dp and 56 dp. System-swipe bands at the very top and bottom are excluded. `BrightnessSwipe.claims` requires movement within the long-press budget and vertical steepness greater than twice the horizontal component, so a thumb starting a page turn cannot be mistaken for brightness. `valueFor` maps vertical travel into a cubic-shaped brightness range so the dim end retains fine control; values are clamped to `[0, 1]`. A `Smoother` weights recent frames and settles exactly two frames after the target stops changing.

Clamping is deliberate: even a fast flick across the edge snaps to the nearest valid value instead of overshooting to fully bright. The ADR explains why brightness lives at the edge and why the lift must commit once.

```mermaid
flowchart TD
    Down(["Edge touch"]) --> Strip{"inStrip(edge,x,y,w,h)?"}
    Strip -->|No| Page["Pass to page gesture pipeline"]
    Strip -->|Yes| Drag["Track dx/dy and elapsedMs"]
    Drag --> Claims{"claims(dx,dy,elapsed,longPress)?"}
    Claims -->|No| Page
    Claims -->|Yes| Value["valueFor(start, dy, height) clamp 0..1"]
    Value --> Smooth["Smoother.step(value)"]
    Smooth --> Commit["On lift: settleBrightness(slot, preview)"]
    Commit --> Page
```

**Diagram sources **
- [BrightnessSwipe.kt:1-105](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/BrightnessSwipe.kt#L1-L105)

**Section sources**
- [BrightnessSwipe.kt:1-105](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/BrightnessSwipe.kt#L1-L105)

### FocusReadingOverlay — transient dimmed sentence reader
`FocusReadingOverlay` dims the blurred underlying page and centres a single sentence using the reader's theme, font family, weight, line-height, and letter-spacing. It computes a scrim alpha tuned for e-Ink, scrolling, or LCD, sizes text via measurement, and supports bilingual colour splitting. Accessibility exposes previous/next sentence and toggle-control actions. Taps dismiss or show chrome; horizontal drags navigate sentences.

It calls `focusDisplayText(text, originalLength, originalColor, translationColor)` to paint the original line in `originalColor` and the translated line in `translationColor` when `originalLength` is non-null and points exactly at the newline between the two lines. One-language sentences remain monochrome.

```mermaid
flowchart TD
    Show(["Sentence + chrome state"]) --> Dim["Box with theme scrim alpha"]
    Dim --> Text["focusDisplayText(text, originalLength, ...)"]
    Text --> Split{"originalLength\npoints at newline?"}
    Split -->|Yes| Bilingual["Original line in originalColor\nTranslation line in translationColor"]
    Split -->|No| Mono["Single-span text"]
    Dim --> Gestures{"Tap or drag?"}
    Gestures -->|Tap, chrome visible| Hide["onHideChrome()"]
    Gestures -->|Tap, chrome hidden| Resolve["actionAt(...)"]
    Resolve -->|Chrome| ShowMenu["onShowChrome()"]
    Resolve -->|Turn| Navigate["onNext / onPrevious"]
    Resolve -->|Inert| Idle["No-op"]
    Gestures -->|Horizontal drag| Threshold{"|delta| > threshold?"}
    Threshold -->|Yes| Navigate
    Threshold -->|No| Idle
```

**Diagram sources **
- [FocusReadingOverlay.kt:70-302](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L70-L302)

**Section sources**
- [FocusReadingOverlay.kt:70-302](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L70-L302)

### FocusReadingHud — head bar and bottom pill
`FocusReadingHud` renders a quiet top app bar with exit button, chapter/progress summary, and typography controls, plus a bottom floating pill that carries the active sentence controls. The bottom pill is implemented by the private `FocusBottomPill` function.

`FocusBottomPill` short-circuits when `state.followingReadAloud` is set: it composes `FocusReadAloudPill` from `FocusReadAloudHud.kt` and returns immediately, skipping the mode-segmented `ModeSegmentedToggle` plus inline auto-advance speed row. The early return is kept intentionally rather than being refactored into a shared builder, because keeping the normal branch byte-identical to upstream means a later merge cannot accidentally drop the fork branch. While in voice-only mode the pill shows only previous / play-pause / next; speed and manual-auto switching stay in the dedicated read-aloud controls so the two surfaces cannot disagree about who is speaking.

When following reads aloud is disabled, the normal pill draws the automatic/manual segmented toggle and, in auto mode, the slower/wpm/faster row followed by the play/pause button. In manual mode it draws previous and next. The reusable play/pause and generic control buttons are now exposed as `internal fun FocusPlayPauseButton` and `internal fun FocusControlButton` so the voice-only pill can reuse them instead of reimplementing icon styling.

```mermaid
flowchart TD
    State{"state.followingReadAloud?"}
    State -->|Yes| VOnly["FocusReadAloudPill\nprevious | playpause | next"]
    State -->|No| ModeSeg["ModeSegmentedToggle\nManual | Auto"]
    ModeSeg --> Auto{"autoAdvance?"}
    Auto -->|Yes| Speed["slower | wpm | faster\nplaypause"]
    Auto -->|No| ManualPrevNext["previous | next"]
```

**Diagram sources **
- [FocusReadingHud.kt:261-370](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingHud.kt#L261-L370)
- [FocusReadAloudHud.kt:34-79](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadAloudHud.kt#L34-L79)
- [FocusReadingHud.kt:427-477](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingHud.kt#L427-L477)

**Section sources**
- [FocusReadingHud.kt:261-477](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingHud.kt#L261-L477)

### FocusReadAloudHud — voice-only bottom pill
`FocusReadAloudPill` renders a `ChromeCard` containing a `FlowRow` of the previous, play-pause, and next controls. It uses `FocusControlButton` and `FocusPlayPauseButton` directly from `FocusReadingHud`, so both the normal bottom pill and the voice-only pill share the same visual identity and semantics. Voice ownership of the sentence means manual/auto switching and speed adjustment stay out of this pill and live in the read-aloud controls surface.

**Section sources**
- [FocusReadAloudHud.kt:1-79](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadAloudHud.kt#L1-L79)

### focusDisplayText — bilingual colour splitting
The internal `focusDisplayText(text, originalLength, originalColor, translationColor)` helper builds an `AnnotatedString` with two spans when `originalLength` is non-null, lies strictly inside `text.length`, and the character at that index is `'\n'`. It paints the leading substring in `originalColor`, emits the newline literally, and paints the remainder in `translationColor`. Otherwise the entire string is appended as a single span so one-language sentences render unchanged. Callers pass `display.originalLength` down from `FocusTranslatedReading` and `FocusReadAloud`, which preserves the exact length of the original source segment before translation was appended.

**Section sources**
- [FocusReadingOverlay.kt:255-276](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L255-L276)
- [FocusReadingController.kt:187-220](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingController.kt#L187-L220)

### ReaderSidePane — responsive pane selection
`resolveReaderSidePane` picks a paned or collapsed presentation based on `windowWidth()` and `foldPosture`. It is recomposed on window resize and posture change, so it survives orientation changes without losing state. The more sheet sits beside it on wider surfaces and replaces it on narrow ones.

**Section sources**
- [ReaderSidePane.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderSidePane.kt)
- [ReaderScreen.kt:6820-6824](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L6820-L6824)

### ReaderMoreSheet — reading actions menu
`ReaderMoreSheet` is composed at the root of the reader screen whenever chrome should appear. It hosts reading actions such as bookmarks, go-to-page, table of contents, and typography settings. It closes chrome, returning focus to the page, and participates in predictive back.

**Section sources**
- [ReaderMoreSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderMoreSheet.kt)
- [ReaderScreen.kt:7060](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L7060)

### FontSizeHud — transient size indicator
`FontSizeHud` appears briefly when the user resizes type, typically paired with a pinch or slider change. Because it is a pure visual overlay with no gesture claim, it never blocks taps.

**Section sources**
- [FontSizeHud.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FontSizeHud.kt)

### Endpaper — chrome-free preface and back matter
`Endpaper` renders preface/back matter without the usual top strip or footer chrome. It scrolls natively, which is why the touch pipeline explicitly ignores vertical drags inside it when considering brightness. Navigation callbacks (`onLeftEndpaper`) bubble up to the host.

**Section sources**
- [Endpaper.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/Endpaper.kt)
- [ReaderScreen.kt:4879-4900](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4879-L4900)

### ExternalLinkDialog — safe outbound link policy
`ExternalLinkDialog` wraps potentially dangerous navigations. It presents confirmation before leaving the reader context, keeping the reader's session and position intact when declined.

**Section sources**
- [ExternalLinkDialog.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ExternalLinkDialog.kt)

### ReaderPredictiveBack — Android 13+ back animation participation
`ReaderPredictiveBack` connects the reader's visible states to the system back animation so users see a realistic exit trajectory. When chrome is showing, closing it is often the right cancellation rather than returning to the library.

**Section sources**
- [ReaderPredictiveBack.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderPredictiveBack.kt)

### ReaderFoldPosture — flat vs tabletop adaptation
`ReaderFoldPosture` abstracts hinge posture as Flat or Tabletop. The compositor uses it to choose pane widths and whether to centre content across the spine. It is updated from activity lifecycle events and configuration changes.

**Section sources**
- [ReaderFoldPosture.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderFoldPosture.kt)

### ReaderPresence — visibility counter
`ReaderPresence` holds an atomic counter of open readers, exposed as `isOpen`. It is incremented on open and decremented on close. A counter—not a flag—is used because rotation starts the new activity before finishing the old one; a flag would read closed in that gap. Settings sync observes `isOpen` to avoid refreezing or overwriting a live reader.

```mermaid
stateDiagram-v2
    [*] --> Closed : opened()
    Closed --> Open : opened()
    Open --> Open : opened()
    Open --> Closed : closed()
```

**Diagram sources **
- [ReaderPresence.kt:1-31](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderPresence.kt#L1-L31)

**Section sources**
- [ReaderPresence.kt:1-31](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderPresence.kt#L1-L31)

### Ownership and visibility model
Visibility and ownership have three rules:

1. Listeners register only while relevant. Brightness stripping is checked from the touch handler; `ReaderTapZones` is active as an `InputListener`; the more sheet exists only when chrome is showing.
2. Conflicts resolve by serial ownership. Each pointer gets a serial number; the first eligible handler claims it; lift releases it. Long-pressed touches retain ownership, so an accidental brightness slide does not suddenly become a text selection mid-finger.
3. Orientation and posture changes recompute rather than recreate. State flows through `remember*` and `StateFlow`; posture comes from a flow observer; window width feeds side-pane selection.

```mermaid
flowchart LR
    Event["Pointer event"] --> Serial["Assign serial, begin claim"]
    Serial --> EdgeCheck{"Edge strip + steep?"}
    EdgeCheck -->|Yes| Bright["Claim = brightness"]
    EdgeCheck -->|No| Probe["Probe overlays + pinch + curl"]
    Probe --> Owner{"Any owner?"}
    Owner -->|Yes| Held["Hold until lift"]
    Owner -->|No| Pass["Pass to page renderer"]
    Lift["Pointer lift"] --> Release["Clear owner, close claim"]
    Release --> Event
```

**Diagram sources **
- [ReaderScreen.kt:4500-4720](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4500-L4720)
- [ReaderTapZones.kt:60-120](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderTapZones.kt#L60-L120)

## Dependency Analysis
The chrome layer depends on settings for layout, on the navigator for page-turn semantics, and on the reader preference state for theme and typography. Overlays depend on each other indirectly through shared state, not through direct imports wherever possible.

```mermaid
graph LR
    ReaderScreen["ReaderScreen"] --> TapZones["ReaderTapZones"]
    ReaderScreen --> Bright["BrightnessSwipe"]
    ReaderScreen --> SidePane["ReaderSidePane"]
    ReaderScreen --> MoreSheet["ReaderMoreSheet"]
    ReaderScreen --> Huds["FontSizeHud"]
    ReaderScreen --> Endpaper["Endpaper"]
    ReaderScreen --> Dialog["ExternalLinkDialog"]
    ReaderScreen --> PB["ReaderPredictiveBack"]
    ReaderScreen --> FP["ReaderFoldPosture"]
    ReaderScreen --> Overlay["FocusReadingOverlay"]
    Overlay --> HUD["FocusReadingHud"]
    HUD --> AloudHUD["FocusReadAloudHud"]
    TapZones --> Navigator["OverflowableNavigator"]
    TapZones --> Layout["TapLayout / TapSideWidth"]
    MoreSheet --> Navigator
    SidePane --> FP
```

**Diagram sources **
- [ReaderScreen.kt:249-297](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L249-L297)
- [ReaderTapZones.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderTapZones.kt#L1-L60)
- [FocusReadingHud.kt:261-477](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingHud.kt#L261-L477)

**Section sources**
- [ReaderScreen.kt:249-297](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L249-L297)

## Performance Considerations
- Brightness math is pure Kotlin and tested in isolation, keeping gesture decisions off the UI thread.
- `ValueFor` is a single square-root operation; `Smoother.step` avoids unnecessary redraws by short-circuiting when target equals previous and older.
- Measurement in `FocusReadingOverlay` is scoped behind `MAX_MEASURE` so very wide windows do not force pathological text shaping.
- Overlays avoid registering broad pointer scopes; `pointerInput` keys include only changing parameters so scopes reconfigure instead of tearing down.
- Presence is a lock-free atomic counter, avoiding composition overhead during rotation.
- The `FocusBottomPill` short-circuit returns before composing either `ModeSegmentedToggle` or the auto-advance speed row, so voice-only rendering pays no cost for controls it does not need.
- `focusDisplayText` performs its split check in constant time and short-circuits to a single append for one-language sentences.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

**Overlays blocking taps intended for page turns.** Check whether chrome is currently showing; while chrome is visible, any tap dismisses it. Verify `ReaderTapZones.actionAt` is being called with `scrolling = false` for paginated views, and with `scrolling = true` when the renderer signals scroll mode. Also verify `isPinching` returns false when only one finger is down.

**Brightness adjustments clamping unexpectedly.** `valueFor` clamps the computed value into `[0, 1]`, so rapid swipes may snap rather than continue linearly. This is intentional so flings reach the correct extremes. If the perceived range feels short, adjust `FULL_RANGE_OF_HEIGHT`; if sensitivity is too low, tune `STEEPNESS`. Ensure `topExcluded` and `bottomExcluded` cover the system shade and home-band bands, otherwise the system swipe steals the edge touch.

**Overlays not dismissed on escape or hardware back.** Confirm the predictive back hook is wired in `ReaderPredictiveBack` and that `ReaderMoreSheet` handles back while chrome is showing. Hardware back should follow the same dismissal path; check the Compose `BackHandler` setup in the host. Also confirm `onHideChrome` reaches `ReaderTapZones.onTap`'s chrome-close branch.

**Endpaper interfering with brightness detection.** Vertical drags inside `Endpaper` are treated as scrolling, not brightness. If you add custom chrome in the endpaper region, re-check the early-out in the touch pipeline so your element does not accidentally capture edge drags.

**Focus Bottom Pill showing unexpected controls.** If `state.followingReadAloud` is true, the normal mode-segmented toggle and auto-advance speed row will not render at all — only the voice-only pill will appear. If you expect those controls and they are missing, verify the caller is not setting `followingReadAloud` unintentionally, or confirm that speed and manual/auto switching belong on the read-aloud controls surface instead.

**Bilingual colours not applied.** `focusDisplayText` only splits lines when `originalLength` is non-null and exactly points at the newline character between the original and translated substrings. If bilingual highlighting is not appearing, check that the caller passes the original segment length and that the joined text actually contains the expected newline at that index.

**Section sources**
- [ReaderScreen.kt:4500-4720](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4500-L4720)
- [BrightnessSwipe.kt:45-105](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/BrightnessSwipe.kt#L45-L105)
- [ReaderTapZones.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderTapZones.kt#L60-L200)
- [FocusReadingHud.kt:261-370](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingHud.kt#L261-L370)
- [FocusReadingOverlay.kt:255-276](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L255-L276)

## Conclusion
The reader chrome layer is a thin, owned composition over a single render surface. Ownership is serialised per pointer through `GestureClaim`, gesture recognition is split between `BrightnessSwipe` (vertical edge) and `ReaderTapZones` (page area), and posture/fold/posture changes are observed rather than recreated. The Focus Reading HUD adds a controlled short-circuit in `FocusBottomPill` that swaps in the voice-only pill while following reads aloud, sharing its reusable play-pause and control buttons so neither surface drifts visually. Following the documented conventions—register listeners for the minimum necessary scope, use `actionAt` to agree on tap meaning, always release ownership on lift, and keep upstream branch byte-identity when forking—keeps overlays predictable across devices and configurations.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### A. Configuring tap zone regions
Readers choose how the page is split through `TapLayout`/`TapSideWidth`. To change which edges turn pages and how wide they are, update the stored layout rather than hardcoding fractions. `ReaderTapZones.zoneAt` and `actionAt` translate those into pixels, apply direction, and return the resulting action. Adding a new gesture that needs to participate means either resolving through `actionAt` or claiming the pointer early in the touch pipeline, before `ReaderTapZones.onTap` runs.

**Section sources**
- [ReaderTapZones.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderTapZones.kt#L1-L200)
- [ReaderScreen.kt:4035](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4035)

### B. Adding a new overlay action
Recommended steps:
1. Create the overlay composable in `reader/chrome/` or `reader/focus/` as appropriate to the feature.
2. Expose a single public state object it reads; do not hold internal interaction state at the call site.
3. Insert it into `ReaderScreen` above the renderer so it paints on top.
4. If it consumes pointers, claim them through the same pipeline that `ReaderTapZones` and `GestureClaim` use, releasing on lift.
5. Wire dismissal into chrome hiding and predictive back.
6. Test `actionAt` agrees about taps near the overlay edge.

**Section sources**
- [ReaderScreen.kt:4500-4720](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L4500-L4720)
- [ReaderTapZones.kt:60-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderTapZones.kt#L60-L200)

### C. Handling hardware and predictive back
Use `ReaderPredictiveBack` for Android 13+ animations. Close the most immediate transient UI first—more sheet, dialogs, side pane—before returning to the library. Map Escape/hardware back onto the same dismissal cascade so keyboard and button paths behave identically.

**Section sources**
- [ReaderPredictiveBack.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderPredictiveBack.kt)
- [ReaderMoreSheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ReaderMoreSheet.kt)

### D. Extending the Focus Reading HUD
To adapt the bottom pill further, edit the early-return branch in `FocusBottomPill` inside `FocusReadingHud.kt` so that it composes `FocusReadAloudPill` (from `FocusReadAloudHud.kt`) when `state.followingReadAloud` is set, and leaves the existing `ModeSegmentedToggle` + auto-advance speed row exactly as-is. Keep `FocusPlayPauseButton` and `FocusControlButton` as the shared `internal fun` declarations rather than duplicating icon styling, so both the normal and voice-only pills stay visually identical.

When adding text display variants, extend `focusDisplayText` with an extra parameter only if the colour-splitting decision needs extra context; the existing `originalLength: Int?` argument already allows bilingual sentences to paint each line with its own colour.

**Section sources**
- [FocusReadingHud.kt:261-477](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadingHud.kt#L261-L477)
- [FocusReadAloudHud.kt:34-79](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadAloudHud.kt#L34-L79)
- [FocusReadingOverlay.kt:255-276](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L255-L276)

### E. Cross-references to ADRs
- Advanced reading menu: [0001-advanced-reading-menu.md](file://docs/adr/0001-advanced-reading-menu.md)
- Chrome painted on the page: [0031-the-readers-chrome-is-painted-on-the-page.md](file://docs/adr/0031-the-readers-chrome-is-painted-on-the-page.md)
- Scrolling controls moved into overflow: [0063-reader-scrolling-controls-live-in-overflow.md](file://docs/adr/0063-reader-scrolling-controls-live-in-overflow.md)
- Brightness on the edge: [0064-brightness-on-the-edge.md](file://docs/adr/0064-brightness-on-the-edge.md)
- Night palette is the night picture: [0061-the-night-palette-is-the-night-picture.md](file://docs/adr/0061-the-night-palette-is-the-night-picture.md)
- Tap-zone customization: [0009-tap-zone-customization.md](file://docs/adr/0009-tap-zone-customization.md)
- Pinch on the page: [0022-pinch-on-the-page.md](file://docs/adr/0022-pinch-on-the-page.md)
- Auto scroll controls: [0040-auto-scroll-controls.md](file://docs/adr/0040-auto-scroll-controls.md)

**Section sources**
- [0001-advanced-reading-menu.md](file://docs/adr/0001-advanced-reading-menu.md)
- [0031-the-readers-chrome-is-painted-on-the-page.md](file://docs/adr/0031-the-readers-chrome-is-painted-on-the-page.md)
- [0063-reader-scrolling-controls-live-in-overflow.md](file://docs/adr/0063-reader-scrolling-controls-live-in-overflow.md)
- [0064-brightness-on-the-edge.md](file://docs/adr/0064-brightness-on-the-edge.md)
- [0061-the-night-palette-is-the-night-picture.md](file://docs/adr/0061-the-night-palette-is-the-night-picture.md)
- [0009-tap-zone-customization.md](file://docs/adr/0009-tap-zone-customization.md)