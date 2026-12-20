# User Fonts, Themes & Colors

<cite>
**Referenced Files in This Document**
- [UserFontResources.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/UserFontResources.kt)
- [TypographySheet.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/TypographySheet.kt)
- [PageColorScheme.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageColorScheme.kt)
- [NightImageDim.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/NightImageDim.kt)
- [ReadingColorScheme.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/theme/ReadingColorScheme.kt)
- [ReaderPrefs.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/ReaderPrefs.kt)
- [UserFontRepository.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/UserFontRepository.kt)
- [UserFont.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/fonts/UserFont.kt)
- [0004-user-imported-fonts.md](file://docs/adr/0004-user-imported-fonts.md)
- [0005-warm-light.md](file://docs/adr/0005-warm-light.md)
- [0061-the-night-palette-is-the-night-picture.md](file://docs/adr/0061-the-night-palette-is-the-night-picture.md)
- [0078-custom-reading-theme-colors.md](file://docs/adr/0078-custom-reading-theme-colors.md)
- [0081-reader-theme-menu-and-night-schedule.md](file://docs/adr/0081-reader-theme-menu-and-night-schedule.md)
- [0082-night-reading-brightness-and-image-dimming.md](file://docs/adr/0082-night-reading-brightness-and-image-dimming.md)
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

This document explains how Liseur's reader handles **user fonts**, **typography settings**, **color schemes**, and **theme-related preferences**. These facilities shape what a reader sees when opening a book: the face used for text, the size and spacing of lines, the foreground/background palette (light, dark, sepia, warm paper, night palettes), and the dimming of embedded illustrations during night reading.

The system is split into four cooperating layers:

- **Fonts** — user-imported `.ttf` / `.otf` files are stored content-addressedly under `filesDir`, registered into an EPUB `Container`, and served at a stable absolute URL so Readium can resolve them as publication resources.
- **Typography UI** — the "Aa" typography sheet exposes font selection, size slider, brightness slot selector, theme swatches, and the advanced settings entry.
- **Theme resolution** — a reader's active `ReaderTheme` is resolved from a choice (`Light`, `Dark`, `Auto`, `Custom`, or `Follow app`) plus an optional auto night schedule, then mapped to foreground/background/elevation colors through `ReadingColorScheme`.
- **Night-time behavior** — the night palette is derived from the "night picture", `NOCTURNE` uses pure OLED black with low-glare amber ink, per-mode brightness is remembered across Day/Dark/Night slots, and images on dark pages are CSS-dimmed by `NightImageDim`.

All design decisions are recorded in the ADR archive under `docs/adr/`, which this document references explicitly.

## Project Structure

The typography, color, and theme logic lives under three top-level packages:

- `com.chmouel.liseur.reader` — runtime reader concerns that touch the WebView/page: `UserFontResources`, `PageColorScheme`, `NightImageDim`.
- `com.chmouel.liseur.reader.chrome` — Compose chrome around the page: `TypographySheet`.
- `com.chmouel.liseur.ui.theme` — palette construction: `ReadingColorScheme`.
- `com.chmouel.liseur.data.settings` — persisted state: `ReaderPrefs`, `UserFontRepository`, `fonts.UserFont`.

```mermaid
graph TB
    subgraph "Persistence"
        RP["ReaderPrefs"]
        UFR["UserFontRepository"]
        UF["UserFont"]
    end

    subgraph "Runtime Reader"
        UFRN["UserFontResources<br/>UserFontsContainer"]
        PCST["PageColorScheme<br/>showPagesAs()"]
        NID["NightImageDim<br/>imageDimFactor()"]
    end

    subgraph "UI Layer"
        TS["TypographySheet"]
        RCS["ReadingColorScheme<br/>readingColorScheme()"]
    end

    TS --> RP
    TS --> UFR
    TS --> PCS
    UFRN --> UFR
    UFRN --> UF
    PCS --> RP
    NID --> RP
    RCS --> RP
    UFRN -->|provides fonts via| UFR
```

**Diagram sources**
- [UserFontResources.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/reader/UserFontResources.kt#L1-L119)
- [TypographySheet.kt:1-165](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/TypographySheet.kt#L1-L165)
- [PageColorScheme.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageColorScheme.kt#L1-L50)
- [NightImageDim.kt:1-52](file://app/src/main/kotlin/com/chmouel/liseur/reader/NightImageDim.kt#L1-L52)
- [ReadingColorScheme.kt:1-315](file://app/src/main/kotlin/com/chmouel/liseur/ui/theme/ReadingColorScheme.kt#L1-L315)
- [ReaderPrefs.kt:1123-1258](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/ReaderPrefs.kt#L1123-L1258)
- [UserFontRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/UserFontRepository.kt#L1-L200)
- [UserFont.kt:1-61](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/fonts/UserFont.kt#L1-L61)

**Section sources**
- [UserFontResources.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/reader/UserFontResources.kt#L1-L119)
- [TypographySheet.kt:1-165](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/TypographySheet.kt#L1-L165)
- [PageColorScheme.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageColorScheme.kt#L1-L50)
- [NightImageDim.kt:1-52](file://app/src/main/kotlin/com/chmouel/liseur/reader/NightImageDim.kt#L1-L52)

## Core Components

### User Font Registration and Serving

The `UserFontResources` object defines where imported fonts appear to live inside every book:

- `DIR = "__liseur_fonts__"` — a doubled, underscored directory that cannot collide with a real EPUB entry.
- `PACKAGE_ORIGIN = "https://readium_package/"` — the package host name; it is spelled out directly because the framework constant is `internal`. A Readium upgrade changing this name would break imported fonts silently, so this constant is the first place to inspect.

`UserFontResources.url(font)` builds the absolute URL a font is declared and served at. The matching function `match(url, fonts)` strips fragment and query, length-gates the href at `MAX_HREF = 256`, and does exact string equality against either the absolute or relative href. No path traversal is possible because nothing is ever joined onto the font directory.

`UserFontsContainer` wraps the list of fonts and is offered to the navigator as part of every book. Its `get(url)` consults the registry, guards on `it.file.isFile`, and returns a `FileResource` for the matched file. The `fonts` lambda is read on each call rather than captured once, so a font imported while a book is open becomes servable the moment the navigator asks for it — enabling import to reflow the page in place.

```mermaid
classDiagram
    class UserFont {
        +String digest
        +String displayName
        +File file
        +String extension
        +Boolean italic
        +Int staticWeight
        +IntRange weightRange
        +String id
        +String cssName
        +String fileName
    }

    class UserFontResources {
        +String DIR
        +String PACKAGE_ORIGIN
        +url(font) AbsoluteUrl
        -absoluteHref(fileName) String
        -relativeHref(fileName) String
        +match(url, fonts) UserFont?
    }

    class UserFontsContainer {
        -fonts : () -> List~UserFont~
        +entries Set~Url~
        +get(url) Resource?
        +close() void
    }

    UserFontsContainer --> UserFontResources : "uses match()"
    UserFontsContainer --> UserFont : "contains"
```

**Diagram sources**
- [UserFontResources.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/reader/UserFontResources.kt#L1-L119)
- [UserFont.kt:1-61](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/fonts/UserFont.kt#L1-L61)

**Section sources**
- [UserFontResources.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/reader/UserFontResources.kt#L1-L119)
- [UserFont.kt:1-61](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/fonts/UserFont.kt#L1-L61)

### TypographySheet — Font Size, Spacing, Line Height, and Per-Mode Choices

`TypographySheet` is the Composable behind the "Aa" sheet. It presents, from top to bottom:

1. **Reading theme row** — delegated to `ReadingThemeRow`, passing light/dark theme selectors, the auto night mode toggle, night schedule callbacks, custom accent callback, and the "dim images in dark" callback.
2. **Font size slider** — bound to `prefs.fontSize`; enabled only when the current book honours anything (disabled for fixed-layout books).
3. **Brightness slider** — bound to `prefs.effectiveBrightness(readingTheme, eInk)`, driven by `brightnessSlotFor(readingTheme)` so the correct slot (Day/Dark/Night) is edited.
4. **Font dropdown** — `rememberFontLibrary` supplies bundled and imported faces; `onSelected`, `onImport`, and `onRemove` update the repository.
5. **Advanced row** — opens the advanced reading settings screen.

The sheet deliberately stays short: anything set once, if ever, sits further in behind the Advanced row. For fixed-layout books the size and face sliders are disabled, and a `FixedLayoutNotice` is shown.

```mermaid
flowchart TD
    Start([TypographySheet composable]) --> Sheet["Open modal bottom sheet"]
    Sheet --> Fixed{"Book reshaped?"}
    Fixed -->|No| Notice["Show FixedLayoutNotice"]
    Fixed -->|Yes| Theme["ReadingThemeRow"]
    Theme --> Size["ReadingFontSizeSlider (enabled)"]
    Notice --> Theme
    Size --> Bright["ReadingBrightnessSlider<br/>slot = brightnessSlotFor(theme)"]
    Bright --> Font["ReadingFontDropdown<br/>imported + onImport/onRemove"]
    Font --> Adv["AdvancedRow (always last)"]
    Adv --> End([Close and apply changes])
```

**Diagram sources**
- [TypographySheet.kt:63-143](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/TypographySheet.kt#L63-L143)

**Section sources**
- [TypographySheet.kt:1-165](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/TypographySheet.kt#L1-L165)

### PageColorScheme — Foreground/Background/Elevation Derivation

`PageColorScheme.kt` tells a book's pages whether they report themselves as light or dark. The key insight is documented in its kdoc:

- A page's CSS `prefers-color-scheme` does **not** come from Readium or any web setting.
- The system WebView answers it from `android:isLightTheme` on the theme of the context the WebView was created with — the reader activity.
- `Theme.Liseur` only sets that attribute through `values-night`, so without intervention every book saw the system's night mode. Standard Ebooks inverts black-on-transparent title/logo art when the query says dark, leaving white art on a light page (issue #256).

`pageColorSchemeStyle(page)` maps `page.isDarkPage` to the appropriate style resource (`PageColorScheme_Dark` or `PageColorScheme_Light`). `showPagesAs(page)` applies that style to the activity's theme with the "force" flag, then dispatches a configuration change to every nested `WebView` so they redraw in place without reloading — preserving the reading position.

```mermaid
sequenceDiagram
    participant App as "Activity"
    participant PCS as "PageColorScheme"
    participant Theme as "Activity Theme"
    participant WV as "WebView(s)"
    App->>PCS: showPagesAs(page)
    PCS->>Theme: applyStyle(pageColorSchemeStyle(page), true)
    Note over Theme: android:isLightTheme set<br/>via values-night
    PCS->>WV: forEachWebView(dispatchConfigurationChanged)
    WV-->>PCS: configuration redrawn
    Note over WV: In place, no reload,<br/>position preserved
```

**Diagram sources**
- [PageColorScheme.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageColorScheme.kt#L1-L50)

**Section sources**
- [PageColorScheme.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageColorScheme.kt#L1-L50)

### NightImageDim — Image Dimming During Night Reading

`NightImageDim.kt` controls how embedded media is dimmed on dark pages:

- `NIGHT_IMAGE_DIM_FACTOR = 0.65f` for the `NIGHT` brightness slot.
- `DARK_IMAGE_DIM_FACTOR = 0.80f` for standard dark slots.
- `imageDimFactor(theme, dimImagesInDark, eInk)` returns `1.0f` when e-ink is enabled, image dimming is disabled, or the page is not dark — meaning light pages, e-ink, and disabled mode all render at full brightness.

`NightImageDim.scriptFor(factor)` emits a small JavaScript IIFE that targets `<style data-liseur-night-images="1">`:

- When the factor is essentially `1.0f` (≥ `FULL_BRIGHTNESS_EPSILON = 0.995f`), the style element is removed entirely.
- Otherwise a CSS rule `img:not(svg img), video:not(svg video), svg:not(svg svg) { filter: brightness(<factor>) !important; }` is inserted or updated.
- If the document has not finished loading, it returns `'loading'` and retries later.
- `textContent` is only rewritten when it changed, avoiding redundant style recalculations.

**Section sources**
- [NightImageDim.kt:1-52](file://app/src/main/kotlin/com/chmouel/liseur/reader/NightImageDim.kt#L1-L52)

### Warm Light, Night Palette, Custom Colors, and Scheduling

Four ADRs define the color scheme semantics:

| ADR | Topic | Key Decision |
| --- | --- | --- |
| [0005-warm-light.md](file://docs/adr/0005-warm-light.md) | Warm light | A single warmth slider draws an amber tint over the page; superseded by warm night reading themes in ADR 69. |
| [0061-the-night-palette-is-the-night-picture.md](file://docs/adr/0061-the-night-palette-is-the-night-picture.md) | Night palette | The night palette is taken from the room in the night picture: wall (#11161F) gives surfaces, moon (#E3E8F0) gives text, cushion (#EE9F82) gives the one warm accent. Every text pair is at least 4.5:1. |
| [0078-custom-reading-theme-colors.md](file://docs/adr/0078-custom-reading-theme-colors.md) | Custom reading theme colors | `ReaderTheme` and `ReaderThemeChoice` become sealed interfaces with `Preset` variants and a `Custom` case carrying opaque `custom:RRGGBB:RRGGBB`. A WCAG contrast readout (AAA / AA / Low contrast) never blocks Apply. |
| [0081-reader-theme-menu-and-night-schedule.md](file://docs/adr/0081-reader-theme-menu-and-night-schedule.md) | Reader theme menu and night schedule | The quick row presents up to five compact circular swatches (Auto, Light, Dark, Night, Custom). Resolution priority is Custom → autoNightMode → FOLLOW_APP → explicit preset. New preferences (`light_theme`, `dark_theme`, `auto_night_mode`, `night_start_minutes`, `night_end_minutes`, `custom_accent`) travel in backups and sync. |
| [0082-night-reading-brightness-and-image-dimming.md](file://docs/adr/0082-night-reading-brightness-and-image-dimming.md) | Night brightness and image dimming | Per-mode brightness slots (`DAY`, `DARK`, `NIGHT`), true OLED warm dim `NOCTURNE`, illustration dimming via `NightImageDim`, and extra-dim calibration. |

**Section sources**
- [0005-warm-light.md:1-45](file://docs/adr/0005-warm-light.md#L1-L45)
- [0061-the-night-palette-is-the-night-picture.md:1-49](file://docs/adr/0061-the-night-palette-is-the-night-picture.md#L1-L49)
- [0078-custom-reading-theme-colors.md:1-66](file://docs/adr/0078-custom-reading-theme-colors.md#L1-L66)
- [0081-reader-theme-menu-and-night-schedule.md:1-108](file://docs/adr/0081-reader-theme-menu-and-night-schedule.md#L1-L108)
- [0082-night-reading-brightness-and-image-dimming.md:1-114](file://docs/adr/0082-night-reading-brightness-and-image-dimming.md#L1-L114)

## Architecture Overview

The following diagram shows how user fonts, typographic choices, theme selection, and night-time dimming compose into a rendered page.

```mermaid
graph TB
    subgraph "User Intent"
        Import["Import .ttf/.otf"]
        SelectTheme["Select reading theme"]
        AdjustSize["Adjust font size"]
        AdjustBright["Adjust brightness"]
    end

    subgraph "State"
        Repo["UserFontRepository<br/>StateFlow fonts"]
        Prefs["ReaderPrefs<br/>fontSize, theme, brightness, ..."]
        Fonts["UserFont<br/>digest + cssName"]
    end

    subgraph "Apply Surface"
        Container["UserFontsContainer<br/>pub.get(href)"]
        Scheme["ReadingColorScheme<br/>readingColorScheme()"]
        Pager["PageColorScheme<br/>showPagesAs()"]
        Dimmer["NightImageDim<br/>scriptFor()"]
    end

    Import --> Repo
    Repo --> Container
    SelectTheme --> Prefs
    AdjustSize --> Prefs
    AdjustBright --> Prefs
    Prefs --> Scheme
    Prefs --> Pager
    Prefs --> Dimmer
    Fonts --> Container
    Container --> Web["WebView / Readium Page"]
    Scheme --> Web
    Pager --> Web
    Dimmer --> Web
```

**Diagram sources**
- [UserFontResources.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/reader/UserFontResources.kt#L1-L119)
- [TypographySheet.kt:63-143](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/TypographySheet.kt#L63-L143)
- [ReadingColorScheme.kt:70-220](file://app/src/main/kotlin/com/chmouel/liseur/ui/theme/ReadingColorScheme.kt#L70-L220)
- [PageColorScheme.kt:32-50](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageColorScheme.kt#L32-L50)
- [NightImageDim.kt:12-52](file://app/src/main/kotlin/com/chmouel/liseur/reader/NightImageDim.kt#L12-L52)
- [ReaderPrefs.kt:1236-1258](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/ReaderPrefs.kt#L1236-L1258)

## Detailed Component Analysis

### User Font Import Flow

The import pipeline is content-addressed: a font is stored as `<sha256>.<ext>` and known by `user:<sha256>`. The `UserFontRepository` owns the `StateFlow<List<UserFont>>`, starts an async scan under a `Mutex`, and provides `awaitReady()` so the reader can wait for the first scan before taking its font snapshot.

```mermaid
flowchart TD
    Start([UserFontRepository.import]) --> Lock["Acquire lock"]
    Lock --> Exists{"Dir exists?"}
    Exists -->|No| MakeDir["mkdirs()"]
    Exists -->|Yes| Stage
    MakeDir --> Stage["Stage(uri, temp)"]
    Stage --> Parse["SfntFont.parse(bytes)"]
    Parse --> Valid{"Valid font?"}
    Valid -->|No| Cleanup["Delete temp<br/>NotAFont / Unreadable"]
    Valid -->|Yes| Dedupe["Check digest already present"]
    Dedupe --> Present{"Already present?"}
    Present -->|Yes| ReturnPresent["AlreadyPresent(id)"]
    Present -->|No| Write["Write <digest>.<ext><br/>publish StateFlow"]
    Write --> Rescan["rescanLocked()"]
    Rescan --> Done([Imported(id)])
    Cleanup --> Done
    ReturnPresent --> Done
```

**Diagram sources**
- [UserFontRepository.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/UserFontRepository.kt#L120-L200)

Key behaviors worth noting:

- **Content addressing**: IDs survive across device restore because they are the bytes, not a table handle.
- **Staged writes**: a random-UUID temp file is renamed atomically; `renameTo` returning false triggers a real recovery branch that is reachable.
- **Validation**: both `SfntFont.parse` and `loadCheck` (a `Typeface.Builder` run) must pass; plausible sfnt tables are not enough for the device to actually render the face.
- **Variable font axes**: `wght` is clamped to `1..1000` because Readium's `setFontWeight` asserts on the range.
- **Index caching**: only the display name is cached because a font with no `name` table cannot tell us a second time.

**Section sources**
- [UserFontRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/UserFontRepository.kt#L1-L200)
- [UserFont.kt:1-61](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/fonts/UserFont.kt#L1-L61)
- [0004-user-imported-fonts.md:1-173](file://docs/adr/0004-user-imported-fonts.md#L1-L173)

### How Bilingual Color Overrides Interact with the Normal Scheme

Bilingual color overrides are expressed through the same mechanism that custom reading themes use: `ReaderTheme.Custom(backgroundRgb, foregroundRgb)`. Interaction follows these rules, implemented in `readingColorScheme()`:

1. When the page theme is `ReaderTheme.Custom`, the background becomes `paper` and the foreground becomes `page.chromeForeground`.
2. Raised containers are mixed steps (`CONTAINER_LOW`, `CONTAINER`, `CONTAINER_HIGH`, `CONTAINER_HIGHEST`) toward `stepTarget`, which is chosen based on whether the ink clears the highest container; if not, `Black` or `White` is picked depending on the ink's luminance relative to the paper.
3. `onSurfaceVariant` falls back to plain `ink` when the quiet mix fails contrast checks against either the highest container or the paper.
4. `outline` falls back to `ink` when the raw outline fails contrast checks.
5. A `customAccent` is accepted only if it clears `BODY_TEXT` (4.5:1) against both `surfaceContainerHighest` and `background`; otherwise the page's safe default accent is kept.
6. `primary`, `onPrimary`, `primaryContainer`, and `onPrimaryContainer` derive from `candidateAccent` when present, or fall back to the base palette's values.
7. `error` falls back to `ink` when the base error fails contrast; `onError` falls back to `paper`.
8. `scrim` is always `Color.Black` (never tinted), and `surfaceTint` is transparent so a raised surface does not pick up a lilac cast.

For non-custom themes, the foreground and background come from `page.foreground` and `page.background`, with the same container-mixing and accent-checking pipeline.

```mermaid
flowchart TD
    Choose{"page is ReaderTheme.Custom?"}
    Choose -->|Yes| InkStep["Compute stepTarget from contrast"]
    Choose -->|No| MixInk["mix(paper, ink, amount)"]
    InkStep --> Containers["Build container steps"]
    MixInk --> Containers
    Containers --> Accent{"customAccent available?"}
    Accent -->|Yes| CheckAC["clears 4.5:1 vs highest + paper?"]
    Accent -->|No| KeepBase["Use base primary"]
    CheckAC -->|Yes| UseAC["Use candidate accent"]
    CheckAC -->|No| KeepBase
    UseAC --> ErrorCheck{"base.error contrasts?"}
    KeepBase --> ErrorCheck
    ErrorCheck -->|Yes| Final["Copy base with mixed surfaces"]
    ErrorCheck -->|No| Fallback["error=ink, onError=paper"]
```

**Diagram sources**
- [ReadingColorScheme.kt:70-220](file://app/src/main/kotlin/com/chmouel/liseur/ui/theme/ReadingColorScheme.kt#L70-L220)

**Section sources**
- [ReadingColorScheme.kt:1-315](file://app/src/main/kotlin/com/chmouel/liseur/ui/theme/ReadingColorScheme.kt#L1-L315)
- [0078-custom-reading-theme-colors.md:1-66](file://docs/adr/0078-custom-reading-theme-colors.md#L1-L66)

### Per-Reading-Mode Color Overrides and Brightness Slots

Brightness is partitioned into three slots by `brightnessSlotFor(theme)` in `ReaderPrefs`:

- `!theme.isDarkPage` → `DAY` (backed by the existing `"brightness"` float key).
- `theme.isDim || theme == ReaderTheme.AMBER` → `NIGHT` (backed by `"night_brightness"`, default `0.12f` on emissive screens).
- Everything else → `DARK` (backed by `"dark_brightness"`, falling back to `"brightness"` when unset for migration).

On e-ink, hued night presets resolve to `BLACK`, which uses the `DARK` brightness slot, so e-ink effectively has Day and Dark slots.

```mermaid
stateDiagram-v2
    [*] --> DAY
    DAY --> DARK : "!isDarkPage -> isDark && !isDim"
    DARK --> NIGHT : "isDim || AMBER"
    NIGHT --> DARK : "isDark && !isDim"
    DARK --> DAY : "!isDarkPage"
    DAY --> DAY : "keep"
    DARK --> DARK : "keep"
    NIGHT --> NIGHT : "keep"
```

**Diagram sources**
- [ReaderPrefs.kt:1123-1128](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/ReaderPrefs.kt#L1123-L1128)

Per-mode resolution in `resolveTheme(appIsDark, nowMinutes, eInk)` follows this priority:

1. `ReaderThemeChoice.Custom` → custom palette (or `BLACK` / `LIGHT` on e-ink).
2. `autoNightMode` → `darkTheme` when `isNightTime(nowMinutes, nightStartMinutes, nightEndMinutes)` is true, otherwise `lightTheme`.
3. `ReaderThemeChoice.FOLLOW_APP` → `darkTheme` when `appIsDark`, else `lightTheme`.
4. Any explicit preset → that preset.

**Section sources**
- [ReaderPrefs.kt:1123-1258](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/ReaderPrefs.kt#L1123-L1258)
- [0081-reader-theme-menu-and-night-schedule.md:1-108](file://docs/adr/0081-reader-theme-menu-and-night-schedule.md#L1-L108)
- [0082-night-reading-brightness-and-image-dimming.md:1-114](file://docs/adr/0082-night-reading-brightness-and-image-dimming.md#L1-L114)

### Using NightImageDim — Example Scenarios

`imageDimFactor(theme, dimImagesInDark, eInk)` computes the dimming factor applied to `img`, `video`, and top-level `svg:not(svg svg)` elements:

- `eInk || !dimImagesInDark || !theme.isDarkPage` → `1.0f` (no dimming).
- `brightnessSlotFor(theme) == BrightnessSlot.NIGHT` → `0.65f`.
- Otherwise → `0.80f`.

`NightImageDim.scriptFor(factor)` injects or removes the `<style data-liseur-night-images="1">` block. When `clamped >= FULL_BRIGHTNESS_EPSILON`, it removes the element; otherwise it inserts a brightness filter CSS rule and only rewrites `textContent` when it actually changed.

```mermaid
flowchart TD
    Factor(imageDimFactor) --> EInk{"eInk?"}
    EInk -->|Yes| One["Return 1.0f"]
    EInk -->|No| DimOff{"dimImagesInDark?"}
    DimOff -->|No| One
    DimOff -->|Yes| DarkPage{"theme.isDarkPage?"}
    DarkPage -->|No| One
    DarkPage -->|Yes| Slot{"brightnessSlot == NIGHT?"}
    Slot -->|Yes| NightFactor["Return 0.65f"]
    Slot -->|No| DarkFactor["Return 0.80f"]
    NightFactor --> Script["NightImageDim.scriptFor(factor)"]
    DarkFactor --> Script
    One --> Script
    Script --> StyleInsert["Inject or remove<br/>&lt;style data-liseur-night-images&gt;"]
```

**Diagram sources**
- [NightImageDim.kt:12-52](file://app/src/main/kotlin/com/chmouel/liseur/reader/NightImageDim.kt#L12-L52)

**Section sources**
- [NightImageDim.kt:1-52](file://app/src/main/kotlin/com/chmouel/liseur/reader/NightImageDim.kt#L1-L52)
- [0082-night-reading-brightness-and-image-dimming.md:1-114](file://docs/adr/0082-night-reading-brightness-and-image-dimming.md#L1-L114)

## Dependency Analysis

The components depend on each other in a shallow, directed way — there are no circular imports among the core files discussed here.

```mermaid
graph LR
    UFR["UserFontRepository.kt"] --> UF["UserFont.kt"]
    UFR --> SRCH["SfntFont"]
    UFRN["UserFontResources.kt"] --> UFR
    TS["TypographySheet.kt"] --> RP["ReaderPrefs.kt"]
    TS --> UFR
    TS --> RCS["ReadingColorScheme.kt"]
    PCS["PageColorScheme.kt"] --> RP
    NID["NightImageDim.kt"] --> RP
    RCS --> RP
    RP --> RT["ReaderTheme / BrightnessSlot"]
```

**Diagram sources**
- [UserFontResources.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/reader/UserFontResources.kt#L1-L119)
- [TypographySheet.kt:1-165](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/TypographySheet.kt#L1-L165)
- [PageColorScheme.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageColorScheme.kt#L1-L50)
- [NightImageDim.kt:1-52](file://app/src/main/kotlin/com/chmouel/liseur/reader/NightImageDim.kt#L1-L52)
- [ReadingColorScheme.kt:1-315](file://app/src/main/kotlin/com/chmouel/liseur/ui/theme/ReadingColorScheme.kt#L1-L315)

Key coupling points and risks:

- `UserFontResources.PACKAGE_ORIGIN` hard-codes `readium_package`, which mirrors the framework-internal `WebViewServer.PACKAGE_HOSTNAME`. A Readium upgrade that renames this internal constant will silently break imported fonts — see the kdoc warning in `UserFontResources.kt`.
- `UserFontResources.match` does **exact** string equality against absolute or relative hrefs. Nothing is joined onto the font directory, so path traversal is impossible even in principle.
- `UserFontsContainer.fonts` is re-read on every `get(url)` call rather than cached, making hot-reloading of fonts after import guaranteed but slightly more expensive per lookup.
- `showPagesAs` applies the style with the force flag, which survives a system night-mode switch; pages already on screen are sent one configuration change to repaint in place.

**Section sources**
- [UserFontResources.kt:1-119](file://app/src/main/kotlin/com/chmouel/liseur/reader/UserFontResources.kt#L1-L119)
- [PageColorScheme.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageColorScheme.kt#L1-L50)
- [UserFontRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/UserFontRepository.kt#L1-L200)

## Performance Considerations

- **Font scanning**: `UserFontRepository` runs a single rescan under a `Mutex`, so concurrent imports and reads do not publish overlapping lists. The `_ready` `StateFlow` lets callers await the first scan without polling.
- **Hot font availability**: because `UserFontsContainer` reads `fonts()` on each request, a font imported mid-read is immediately servable — no need to reopen the book.
- **Style recalculation minimization**: `NightImageDim.scriptFor` compares `el.textContent !== css` before rewriting, avoiding costly WebView style recalculations when nothing changed.
- **Opaque mixes**: `readingColorScheme` uses `lerp` to solid values rather than alpha blends, because translucency stacks poorly on electronic paper and renders as a dithered smear.
- **Contrast-checked accents**: every candidate accent in `readingColorScheme` is checked against both `surfaceContainerHighest` and `background` before being used, preventing bad custom colors from degrading contrast.
- **Fixed-layout gating**: `TypographySheet` disables font and size controls for fixed-layout books (`reshapeable = readingCss.honoursAnything`) to avoid unnecessary recompositions.

[No sources needed since this section provides general guidance derived from the analyzed files above]

## Troubleshooting Guide

### Fonts Loading Late

**Symptom**: A book opens in the default typeface, then reflows to the imported font a beat later.

**Cause**: The repository's first scan had not completed when the reader took its font snapshot.

**Fix**: Call `UserFontRepository.awaitReady()` before taking the first font snapshot. This suspends until `_ready` flips to true, which happens after the first scan publishes. See the `awaitReady` kdoc in `UserFontRepository.kt` and the comment in ADR 4 about rebuilding the navigator factory with a generation key so the reader stays on the current page.

### Night-Time Images Staying Too Bright

**Symptom**: Photos, diagrams, and illustrations flash at full luminance on dark and night pages.

**Cause**: `dim_images_in_dark` is off, or the brightness slot is `DAY`/`DARK` instead of `NIGHT`, or the page is not recognized as dark.

**Fix**: Ensure `dim_images_in_dark` is enabled. Check that `imageDimFactor` resolves to `0.65f` for `NIGHT` or `0.80f` for `DARK`, and that `NightImageDim.scriptFor` successfully injects the `<style data-liseur-night-images="1">` block. Verify the page reports `prefers-color-scheme: dark` — `PageColorScheme.showPagesAs` drives this via `android:isLightTheme`.

### Custom Colors Bleeding Into Contrast-Sensitive Components

**Symptom**: The top bar, scrubber, typography sheet, and the dialog that changes colors become unreadable.

**Cause**: A custom hex pair such as `#000000` on `#000000` has little or no contrast. Because the reader's chrome is painted on the page (ADR 31), arbitrary pairs can break everything.

**Fix**: The custom color dialog includes a WCAG contrast readout (`AAA`, `AA`, or `Low contrast`) that never blocks Apply, and `readingColorScheme` performs runtime contrast checks: custom `chromeForeground` falls back to whichever of white or black has higher contrast when it cannot clear 4.5:1 against `background`; `outline` and `onSurfaceVariant` fall back to `ink`; `error` falls back to `ink` when contrast fails; `scrim` is always black and `surfaceTint` transparent. On e-ink, a stored custom choice resolves to `BLACK` when `isDarkPage` and `LIGHT` otherwise.

### Imported Font Shows Up as Not-a-Font

**Symptom**: Import returns `NotAFont` or `Unreadable`.

**Cause**: `SfntFont.parse` returned null, or `loadCheck` rejected it, or a security exception occurred after the pick.

**Fix**: Verify the file is a real TTF/OTF and the device can load it. The repository runs `Typeface.Builder` during import specifically to catch plausible-but-unrenderable files early, before they reach the dropdown preview.

**Section sources**
- [UserFontRepository.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/UserFontRepository.kt#L1-L200)
- [NightImageDim.kt:1-52](file://app/src/main/kotlin/com/chmouel/liseur/reader/NightImageDim.kt#L1-L52)
- [PageColorScheme.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageColorScheme.kt#L1-L50)
- [ReadingColorScheme.kt:70-220](file://app/src/main/kotlin/com/chmouel/liseur/ui/theme/ReadingColorScheme.kt#L70-L220)
- [0004-user-imported-fonts.md:1-173](file://docs/adr/0004-user-imported-fonts.md#L1-L173)

## Conclusion

Liseur's reader typography, color, and theme system is built from four cooperating pieces that keep responsibilities sharp:

- **`UserFontResources` / `UserFontsContainer`** serve user fonts as publication resources at stable absolute URLs, with registry-strict matching that eliminates path traversal risk.
- **`TypographySheet`** is the compact "Aa" entry point, presenting theme, size, brightness, and font together, with fixed-layout gating and the Advanced row always last.
- **`PageColorScheme`** forces `android:isLightTheme` on the reader activity so `prefers-color-scheme` is meaningful, repainting pages in place without reload.
- **`NightImageDim`** dims embedded media on dark pages with a factor derived from the brightness slot, inserting or removing a scoped style element and skipping redundant updates.
- **`ReadingColorScheme`** derives the full `ColorScheme` from the page's background/foreground and an optional custom accent, always checking contrast against both the highest container and the page.

The night palette comes from the night picture (ADR 61), `NOCTURNE` is true OLED black with low-glare amber ink (ADR 82), custom pairs carry their own persistence alongside presets (ADR 78), and the theme row plus night schedule resolve in a well-defined priority order (ADR 81). Together these make the reader adaptable to both day and night environments without surprising users.

[No sources needed since this section summarizes without analyzing specific files]

## Appendices

### Appendix A: ADR Reference Index

| ADR | Title | Relevance |
| --- | --- | --- |
| 4 | User-imported fonts | Storage, serving, applying, backup policy |
| 5 | Warm light | Superseded by warm night reading themes |
| 61 | The night palette is the night picture | Night palette derivation |
| 69 | Warm night reading themes | Warm night palettes foundation |
| 78 | Custom reading theme colors | Sealed `ReaderTheme` / `ReaderThemeChoice` |
| 81 | Reader theme menu and night schedule | Quick row, resolution priority, scheduling |
| 82 | Night reading brightness and image dimming | Brightness slots, `NOCTURNE`, `NightImageDim` |

**Section sources**
- [0004-user-imported-fonts.md:1-173](file://docs/adr/0004-user-imported-fonts.md#L1-L173)
- [0005-warm-light.md:1-45](file://docs/adr/0005-warm-light.md#L1-L45)
- [0061-the-night-palette-is-the-night-picture.md:1-49](file://docs/adr/0061-the-night-palette-is-the-night-picture.md#L1-L49)
- [0078-custom-reading-theme-colors.md:1-66](file://docs/adr/0078-custom-reading-theme-colors.md#L1-L66)
- [0081-reader-theme-menu-and-night-schedule.md:1-108](file://docs/adr/0081-reader-theme-menu-and-night-schedule.md#L1-L108)
- [0082-night-reading-brightness-and-image-dimming.md:1-114](file://docs/adr/0082-night-reading-brightness-and-image-dimming.md#L1-L114)

### Appendix B: Installation and Configuration Walkthroughs

#### Installing a User Font

1. Open the typography sheet ("Aa") and choose the font row's "Add a font…" option.
2. Pick a `.ttf` or `.otf` file through the system file picker.
3. The file is copied to `filesDir/fonts/`, hashed, validated with `SfntFont.parse` and `Typeface.Builder`, and published as `user:<sha256>`.
4. While a book is open, the import applies immediately because `UserFontsContainer` re-reads fonts on every lookup.
5. If the book was already open, the navigator factory rebuilds using the new font key, keeping the reader on the current page.

#### Overriding Per-Reading-Mode Colors

1. Open `ReaderThemeCustomizationDialog` from the typography sheet.
2. Choose **Light theme** and **Dark theme** swatch grids independently.
3. Optionally set **Custom colors** (hidden on e-ink) with the two hex codes and swap button.
4. The dialog displays a WCAG contrast badge (AAA / AA / Low contrast); Apply never blocks.
5. Persisted keys: `light_theme`, `dark_theme`, `custom_theme`.

#### Scheduling a Night Palette

1. Enable **Auto night mode** and set **Start** / **End** times using the Material 3 `TimePicker`.
2. `ReaderPrefs.resolveTheme(appIsDark, nowMinutes, eInk)` applies `darkTheme` when `isNightTime` is true and `lightTheme` otherwise.
3. Per-mode brightness is remembered across Day, Dark, and Night slots.
4. Persisted keys: `auto_night_mode`, `night_start_minutes`, `night_end_minutes`, plus the brightness slot keys.

**Section sources**
- [TypographySheet.kt:63-143](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/TypographySheet.kt#L63-L143)
- [UserFontRepository.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/UserFontRepository.kt#L120-L200)
- [ReaderPrefs.kt:1123-1258](file://app/src/main/kotlin/com/chmouel/liseur/data/settings/ReaderPrefs.kt#L1123-L1258)
- [0078-custom-reading-theme-colors.md:1-66](file://docs/adr/0078-custom-reading-theme-colors.md#L1-L66)
- [0081-reader-theme-menu-and-night-schedule.md:1-108](file://docs/adr/0081-reader-theme-menu-and-night-schedule.md#L1-L108)
- [0082-night-reading-brightness-and-image-dimming.md:1-114](file://docs/adr/0082-night-reading-brightness-and-image-dimming.md#L1-L114)