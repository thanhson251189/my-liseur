# Bilingual Colors & Localization Extras

<cite>
**Referenced Files in This Document**
- [bilingual-colors.md](file://docs/fork/bilingual-colors.md)
- [hyllm.md](file://docs/fork/hyllm.md)
- [myupdate.md](file://docs/fork/myupdate.md)
- [BilingualColors.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt)
- [BilingualColorSettings.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColorSettings.kt)
- [MyReadAloudSpeed.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytts/MyReadAloudSpeed.kt)
- [MyUpdateController.kt](file://app/src/main/kotlin/com/chmouel/liseur/myupdate/MyUpdateController.kt)
- [TranslatedPages.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/TranslatedPages.kt)
- [FocusTranslatedReading.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusTranslatedReading.kt)
- [FocusReadAloud.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadAloud.kt)
- [FocusReadingOverlay.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt)
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [PageSwaps.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageSwaps.kt)
- [build.gradle.kts](file://app/build.gradle.kts)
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
This document describes the localization extras bundled with the fork. It covers five features: bilingual color mapping for side-by-side source and translation spans, custom read-aloud playback speed beyond upstream defaults, focus reading integration over translated text, the hyllm local translation integration (removed), and the self-update mechanism driven by `FORK_BUILD`. Each section explains how the feature fits into the reader chrome, the settings screen, and the translation pipeline, plus compatibility constraints across builds and flavors.

## Project Structure
The fork adds several new packages alongside existing reader code. The table below maps each feature to its primary files and where it is wired into the app.

```mermaid
graph TB
    subgraph "Bilingual Colors"
        BC["BilingualColors.kt"]
        BS["BilingualColorSettings.kt"]
        TP["TranslatedPages.kt"]
        PS["PageSwaps.kt"]
        FRS["ReaderScreen.kt"]
        FO["FocusReadingOverlay.kt"]
        FTR["FocusTranslatedReading.kt"]
    end

    subgraph "Read Aloud Speed"
        MAS["MyReadAloudSpeed.kt"]
    end

    subgraph "Self Update"
        MUC["MyUpdateController.kt"]
        CFG["build.gradle.kts"]
    end

    subgraph "Hyllm (Removed)"
        HY["myhyllm/* (deleted)"]
    end

    BC --> TP
    BS --> BC
    TP --> PS
    FRS --> TP
    FO --> BC
    FTR --> FO
    MAS --> FRS
    MUC --> CFG
```

**Diagram sources**
- [BilingualColors.kt:1-75](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt#L1-L75)
- [BilingualColorSettings.kt:1-231](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColorSettings.kt#L1-L231)
- [TranslatedPages.kt:160-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/TranslatedPages.kt#L160-L200)
- [PageSwaps.kt:90-100](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageSwaps.kt#L90-L100)
- [FocusReadingOverlay.kt:75-250](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L75-L250)
- [FocusTranslatedReading.kt:15-116](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusTranslatedReading.kt#L15-L116)
- [MyReadAloudSpeed.kt:1-255](file://app/src/main/kotlin/com/chmouel/liseur/mytts/MyReadAloudSpeed.kt#L1-L255)
- [MyUpdateController.kt:85-130](file://app/src/main/kotlin/com/chmouel/liseur/myupdate/MyUpdateController.kt#L85-L130)
- [build.gradle.kts:80-105](file://app/build.gradle.kts#L80-L105)

**Section sources**
- [bilingual-colors.md:1-104](file://docs/fork/bilingual-colors.md#L1-L104)
- [myupdate.md:1-142](file://docs/fork/myupdate.md#L1-L142)

## Core Components
- **Bilingual colors**: A color-mapping model (`BilingualColors`) distinguishes original-language text from translated text. `BilingualColorPreferences` persists two opaque ARGB values under SharedPreferences key `bilingual_colors`, sharing a single `StateFlow` across instances. When both are null, the reader falls back to the active light/dark theme.
- **Read-aloud speed**: `MyReadAloudSpeed` replaces the upstream six-step list with a fine 0.5x–3x range in 0.1 steps, and exposes cycle steps for notification/media-key cycling. Displayed values are locale-aware; invalid or out-of-range stored speeds snap to the nearest step.
- **Focus reading over translations**: Focus reading carries an optional `originalLength` so the overlay can split the display string into an original-first part and a translated second part, applying the chosen bilingual colors while keeping measurement on the original string.
- **Hyllm local translation**: A removed in-device MT engine using llama-bro; documentation remains as a cautionary reference.
- **Self-update**: `MyUpdateController` drives release checks against GitHub Releases when `BuildConfig.APPLICATION_ID == BASE_APPLICATION_ID` and not debug, comparing `versionName` + `FORK_BUILD` and installing the correct APK flavor.

**Section sources**
- [BilingualColors.kt:10-75](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt#L10-L75)
- [MyReadAloudSpeed.kt:60-110](file://app/src/main/kotlin/com/chmouel/liseur/mytts/MyReadAloudSpeed.kt#L60-L110)
- [MyUpdateController.kt:85-130](file://app/src/main/kotlin/com/chmouel/liseur/myupdate/MyUpdateController.kt#L85-L130)

## Architecture Overview
The following diagram shows how the localized extras integrate with the reader chrome, settings, and translation pipeline.

```mermaid
sequenceDiagram
    participant Settings as "Settings Screen"
    participant Prefs as "BilingualColorPreferences"
    participant Reader as "ReaderScreen"
    participant Pages as "TranslatedPages"
    participant Swaps as "PageSwaps JS"
    participant Overlay as "FocusReadingOverlay"

    Settings->>Prefs: setOriginal(argb) / setTranslation(argb)
    Prefs-->>Reader: StateFlow<BilingualColors> update
    Reader->>Pages: follow(..., colors = prefs.colors)
    Pages->>Swaps: setColors(original, translation) before sync
    Swaps-->>Pages: returns status
    Overlay->>Prefs: collect colors when rendering focus text
    Overlay-->>Overlay: build AnnotatedString with splits
```

**Diagram sources**
- [BilingualColorSettings.kt:46-96](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColorSettings.kt#L46-L96)
- [BilingualColors.kt:28-70](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt#L28-L70)
- [TranslatedPages.kt:165-190](file://app/src/main/kotlin/com/chmouel/liseur/reader/TranslatedPages.kt#L165-L190)
- [PageSwaps.kt:95-100](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageSwaps.kt#L95-L100)
- [FocusReadingOverlay.kt:210-250](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L210-L250)

## Detailed Component Analysis

### Bilingual Color Mapping Model
`BilingualColors` holds two optional ARGB values: `original` and `translation`. If both are null, `isDefault` reports true and the reader falls back to `theme.foreground`. Persistence happens through `BilingualColorPreferences`, which keeps one shared `StateFlow` backed by SharedPreferences keys `original_color` and `translation_color`. Helper functions convert between hex strings (`bilingualColorHex`, `parseBilingualHex`) used by the settings UI.

Key behaviors:
- Null means "follow the app light/dark theme"; the reader must not inject CSS color overrides in that case.
- Changing colors while a translated page is rendered updates existing spans via `setColors`; no re-translation occurs.
- Hex input is always opaque (no alpha channel).

**Section sources**
- [BilingualColors.kt:10-75](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt#L10-L75)
- [bilingual-colors.md:1-104](file://docs/fork/bilingual-colors.md#L1-L104)

### Settings Rows and Dialog
`BilingualColorRows` renders two rows ("Original color", "Translation color") under the bilingual toggle in MoxhiMT and QT Translator settings. Tapping opens `BilingualColorDialog`, which shows three RGB sliders, a live preview swatch, a hex text field validated by `parseBilingualHex`, a default button that clears the setting, and Apply/Cancel buttons. `ColorRow` shows either the stored hex or the fallback theme label with a circular color preview.

**Section sources**
- [BilingualColorSettings.kt:46-231](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColorSettings.kt#L46-L231)

### Translated Page Rendering Pipeline
`TranslatedPages.follow` accepts a `StateFlow<BilingualColors>` parameter. During collection, it merges layout/state/swaps/spoken/colors, and whenever the color pair changes it calls the page’s JavaScript `PageSwaps.setColors(original, translation)` before synchronizing swaps. `PageSwaps` exposes `setColors` and uses a generalized `styleSwaps` approach so span rewriting stays in place and does not trigger another translation.

**Section sources**
- [TranslatedPages.kt:160-200](file://app/src/main/kotlin/com/chmouel/liseur/reader/TranslatedPages.kt#L160-L200)
- [PageSwaps.kt:95-100](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageSwaps.kt#L95-L100)

### Focus Reading Integration
When bilingual mode is active, focus translators produce a `FocusDisplayText` whose `originalLength` equals the length of the original string. `FocusSentenceTranslator.display` carries this downstream; `FocusReadAloud` returns the same structure including `originalLength`. `FocusReadingOverlay` receives `originalLength` and builds an `AnnotatedString` that paints the first `originalLength` characters with the original color and the rest with the translation color; if the color is null it falls back to `theme.foreground`. Measurement continues to use the original string so underline/spacing stays consistent.

```mermaid
flowchart TD
    Start(["Focus sentence available"]) --> HasBilingual{"Bilingual mode?"}
    HasBilingual -->|No| Plain["Render original only"]
    HasBilingual -->|Yes| Compute["Compute originalLength"]
    Compute --> Split["Split text at originalLength"]
    Split --> OriginalSpan["Paint original segment<br/>with original color (or theme)"]
    OriginalSpan --> TranslationSpan["Paint translation segment<br/>with translation color (or theme)"]
    TranslationSpan --> Measure["Measure using original string"]
    Measure --> Render(["Draw overlay"])
```

**Diagram sources**
- [FocusTranslatedReading.kt:15-116](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusTranslatedReading.kt#L15-L116)
- [FocusReadAloud.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadAloud.kt#L1-L30)
- [FocusReadingOverlay.kt:245-250](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L245-L250)

### Custom Read-Aloud Speed
`MyReadAloudSpeed.STEPS` contains 26 values from 0.5 to 3.0 in 0.1 increments. `of(stored)` rounds any persisted value to the nearest step, clamping to [0.5, 3.0] and defaulting to 1.0 for non-finite values. `CYCLE_STEPS` defines the practical sequence used by notification and headset media controls. `number()` formats according to the current locale, and `commandLabel()` produces labels like "1.3×". The Composable `MySpeedButton` renders a slider and +/- buttons that call `feature.setSpeed(...)`.

**Section sources**
- [MyReadAloudSpeed.kt:60-255](file://app/src/main/kotlin/com/chmouel/liseur/mytts/MyReadAloudSpeed.kt#L60-L255)

### Hyllm Local Translation Integration (Removed)
The hyllm engine used llama-bro to run a Tencent Hy-MT3 model on-device. It was removed because inference was too slow (~6 tok/s on MediaTek) and Android SELinux forbids executing an app-written binary. All `myhyllm/` code, `Hy*` preference keys, and hooks were deleted, and `minSdk` reverted to the upstream level. Retained documentation captures lessons learned about packaging native libraries inside-process versus launching a subprocess.

**Section sources**
- [hyllm.md:1-107](file://docs/fork/hyllm.md#L1-L107)

### Self-Update Mechanism Driven by FORK_BUILD
The self-updater checks GitHub Releases for the fork repository and installs an updating APK only when `BuildConfig.APPLICATION_ID == BASE_APPLICATION_ID` ("com.chmouel.liseur.fork") and not running in debug. On app start, `onAppStart()` checks a pending cached APK and the configured check mode (`OFF`, `DAILY`, `ON_LAUNCH`). When a newer release tag is found, the controller stores the pending tag and SHA-256 digest, downloads the matching flavor APK (`app-play-release.apk` or `app-foss-release.apk`), verifies the size and digest, then hands off to Android's install flow. `FORK_BUILD` is compiled into the APK via `buildConfigField("int", "FORK_BUILD", ...)` and compared against the remote tag.

```mermaid
sequenceDiagram
    participant App as "MainActivity"
    participant Ctrl as "MyUpdateController"
    participant GH as "GitHub API"
    participant Cache as "cache/myupdate/"
    participant Installer as "Android Install"

    App->>Ctrl: onAppStart()
    Ctrl->>Cache: restore pending APK?
    Ctrl->>GH: GET releases/latest
    GH-->>Ctrl: tag vX.Y.Z-fork.N
    Ctrl->>Ctrl: compare with VERSION_NAME + FORK_BUILD
    alt Newer available
        Ctrl->>Cache: download matching flavor APK
        Ctrl->>Ctrl: verify SHA-256 digest
        Ctrl->>Installer: install signed APK
    else Up to date
        Ctrl-->>App: idle / show subtitle
    end
```

**Diagram sources**
- [MyUpdateController.kt:85-130](file://app/src/main/kotlin/com/chmouel/liseur/myupdate/MyUpdateController.kt#L85-L130)
- [build.gradle.kts:80-105](file://app/build.gradle.kts#L80-L105)
- [myupdate.md:1-142](file://docs/fork/myupdate.md#L1-L142)

### Compatibility Constraints
- **Bilingual colors**: Only active when bilingual mode is enabled. Turning bilingual mode off leaves translation-only text unstyled. Null colors fall back to the theme; changing colors at runtime must not re-translate pages.
- **Read-aloud speed**: The slider replaces upstream speed selection once fork hooks are applied; upstream `ReadAloudSpeed` stays untouched but unused. Invalid or out-of-range saved speeds snap into the valid range.
- **Focus reading**: Requires `originalLength` to be carried through `FocusSentence`, `FocusReadingState`, `ReaderActivity`, and `ReaderViewModel`. When absent, overlays render without bilingual splitting.
- **Self-update**: Disabled for debug/dev builds and for official Play/F-Droid signatures, preventing cross-install interference. APK names in a release must remain `app-foss-release.apk` / `app-play-release.apk`, and `FORK_BUILD` must be incremented per fork release so the current build does not propose itself.
- **Hyllm**: Not present in current builds; `minSdk` is unchanged.

**Section sources**
- [bilingual-colors.md:1-104](file://docs/fork/bilingual-colors.md#L1-L104)
- [myupdate.md:1-142](file://docs/fork/myupdate.md#L1-L142)
- [build.gradle.kts:80-105](file://app/build.gradle.kts#L80-L105)

## Dependency Analysis
The fork-localized features depend on shared preferences, the WebView-backed page swapping bridge, and the focus reading state machine. Self-update depends on OkHttp, FileProvider, and package signature validation.

```mermaid
graph LR
    Prefs["BilingualColorPreferences"]
    Rows["BilingualColorRows"]
    Pages["TranslatedPages.follow"]
    Swaps["PageSwaps.setColors"]
    Overlay["FocusReadingOverlay"]
    Focus["FocusTranslatedReading / FocusReadAloud"]
    Speed["MyReadAloudSpeed"]
    Update["MyUpdateController"]
    BuildCfg["buildConfigField FORK_BUILD"]

    Rows --> Prefs
    Prefs --> Pages
    Pages --> Swaps
    Overlay --> Prefs
    Focus --> Overlay
    Speed --> Overlay
    Update --> BuildCfg
```

**Diagram sources**
- [BilingualColors.kt:28-70](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt#L28-L70)
- [BilingualColorSettings.kt:46-96](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColorSettings.kt#L46-L96)
- [TranslatedPages.kt:165-190](file://app/src/main/kotlin/com/chmouel/liseur/reader/TranslatedPages.kt#L165-L190)
- [PageSwaps.kt:95-100](file://app/src/main/kotlin/com/chmouel/liseur/reader/PageSwaps.kt#L95-L100)
- [FocusTranslatedReading.kt:15-116](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusTranslatedReading.kt#L15-L116)
- [FocusReadAloud.kt:1-30](file://app/src/main/kotlin/com/chmouel/liseur/reader/focus/FocusReadAloud.kt#L1-L30)
- [FocusReadingOverlay.kt:210-250](file://app/src/main/kotlin/com/chmouel/liseur/reader/chrome/FocusReadingOverlay.kt#L210-L250)
- [MyUpdateController.kt:95-130](file://app/src/main/kotlin/com/chmouel/liseur/myupdate/MyUpdateController.kt#L95-L130)
- [build.gradle.kts:80-105](file://app/build.gradle.kts#L80-L105)

## Performance Considerations
- Bilingual color swapping avoids re-translating pages; spans are updated in place via the `styleSwaps`/`unwrapStyled` replacement of the older `italiciseDialogue` logic.
- `BilingualColorPreferences` shares a single `StateFlow`, avoiding duplicate listeners across readers and focus components.
- Read-aloud speed snapping to nearest step prevents drift in TTS engines that expect exact values.
- Self-update cancels OkHttp calls on completion and guards against redirect loops by disabling SSL redirects, reducing background work after a dialog is dismissed.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide
- Colors do not appear in focus reading: verify bilingual mode is on and that `originalLength` is non-null when focus text is produced.
- Color change does not apply immediately: ensure `setColors` is invoked from `TranslatedPages.follow` during the active merge loop and that `PageSwaps.sync` has not rewritten positions differently.
- Read-aloud speed reset after restart: the stored value must round-trip through `MyReadAloudSpeed.of`; values outside [0.5, 3.0] clamp to endpoints.
- Self-update never offers a new version: confirm the installed application ID matches `BASE_APPLICATION_ID`, that the build is not debug, that `FORK_BUILD` was incremented with the release, and that the release tag format differs from the installed one.

**Section sources**
- [bilingual-colors.md:1-104](file://docs/fork/bilingual-colors.md#L1-L104)
- [myupdate.md:1-142](file://docs/fork/myupdate.md#L1-L142)

## Conclusion
These fork extras extend Liseur’s localization experience: bilingual colors distinguish source and translation spans across both the translated page and focus reading, custom read-aloud speed gives fine-grained control past upstream limits, focus reading correctly advances over translated segments using `originalLength`, and the self-update system automates installation of new fork releases while respecting package signatures and flavor-specific APK naming. Hyllm serves as a recorded example of a locally-run translator that was removed due to performance and platform constraints.

[No sources needed since this section summarizes without analyzing specific files]