# Introduction & Scope

<cite>
**Referenced Files in This Document**
- [README.md](file://README.md)
- [DEVELOPER.md](file://DEVELOPER.md)
- [MY_CHANGES.md](file://MY_CHANGES.md)
- [app/build.gradle.kts](file://app/build.gradle.kts)
- [build.gradle.kts](file://build.gradle.kts)
- [docs/SCREENSHOTS.md](file://docs/SCREENSHOTS.md)
- [docs/PRIVACY.md](file://docs/PRIVACY.md)
- [docs/adr/0010-translation-on-selection.md](file://docs/adr/0010-translation-on-selection.md)
- [docs/adr/0023-position-sync-versus-whispersync.md](file://docs/adr/0023-position-sync-versus-whispersync.md)
- [docs/adr/0015-custom-server.md](file://docs/adr/0015-custom-server.md)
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
Liseur is an open-source Android reader for EPUBs with fine-grained reading settings, a notebook, vocabulary drilling, read-aloud, and translation options. It renders local EPUBs and discovers books through several providers: calibre-web, Komga, BookOrbit, liseur-sync, Google Drive (Play build only), Hardcover (Play build only), any OPDS catalog, and its custom OPDS + KOReader pairing. The app targets phone and tablet users who want precise control over typeface, theme, spacing, margins, scrolling, and footnote behavior while keeping their position, notes, annotations, reading status, and statistics across devices.

This fork keeps all upstream behaviors that do not depend on `play`-only integration and adds optional features under `my*` packages. Fork-only code is deliberately isolated so upgrades from the original repository remain straightforward. Distribution differences are built at compile time through two flavors, both sharing the same application namespace but with different package names and included services.

**Section sources**
- [README.md:1-158](file://README.md#L1-L158)
- [docs/PRIVACY.md:1-140](file://docs/PRIVACY.md#L1-L140)
- [DEVELOPER.md:1-80](file://DEVELOPER.md#L1-L80)

## Project Structure
The project follows Gradle source sets under `app/src`. Every new feature should live in a small module or package and connect to the shared code only through documented hooks.

| Source-set | Purpose |
|---|---|
| `main` | Shared Liseur library: rendering, library, sync, dictionary, read-aloud, companion, navigation, UI, and resource defaults. |
| `foss` | F-Droid/GitHub distribution. No Play-specific SDKs; no Gemini client; no automatic reporting SDK. |
| `play` | Google Play distribution. Adds Gemini read-aloud, Gemini translation, ML Kit translation, Google Drive sync, and Hardcover tracking. Code lives under `app/src/play/` and `app/src/testPlay/`. |
| `dev` | Side-by-side debug APK named `My Liseur (dev)`. Shares the production database layout during normal development builds but installs beside the real app when using the `.dev` build type. Resources live in `src/dev/res/`. |
| `test` | JVM and instrumented tests supporting both distributions. |

At runtime, `foss` and `play` still share application id, version, and signing identity except for the `.dev` build type, which uses `com.chmouel.liseur.fork.dev`. Only the Play distribution defines a default reporting token and includes the proprietary service modules.

```mermaid
graph TB
    Main["app/src/main<br/>Shared reader logic"]
    Foss["app/src/foss<br/>F-Droid / GitHub resources and overrides"]
    Play["app/src/play<br/>Gemini, Drive, Hardcover, ML Kit"]
    Dev["app/src/dev<br/>Side-by-side dev resources"]
    Test["app/src/test<br/>JVM and device tests"]

    Flavor["Product flavors: foss, play"]
    BuildType["Build types: debug, release, dev, devOptimized"]

    Flavor --> Foss
    Flavor --> Play
    BuildType --> Dev
    Main --> Flavor
    Main --> Test
    Test --> Foss
    Test --> Play
```

**Diagram sources**
- [app/build.gradle.kts:154-165](file://app/build.gradle.kts#L154-L165)
- [app/build.gradle.kts:106-148](file://app/build.gradle.kts#L106-L148)
- [DEVELOPER.md:20-45](file://DEVELOPER.md#L20-L45)

**Section sources**
- [app/build.gradle.kts:30-80](file://app/build.gradle.kts#L30-L80)
- [app/build.gradle.kts:115-170](file://app/build.gradle.kts#L115-L170)
- [DEVELOPER.md:20-80](file://DEVELOPER.md#L20-L80)
- [build.gradle.kts:1-8](file://build.gradle.kts#L1-L8)

## Core Components
A newcomer can think of the app as five cooperating concerns rather than one big screen:

1. **Local EPUB rendering.** Open-typefaces and publisher fonts render light, dark, warm, or OLED Black pages. Footer content, highlights, margin notes, bookmarks, footnotes, and inline dictionaries stay close to text.
2. **Multi-provider library discovery.** Browse local folders or connected catalogs, including calibre-web, Komga, BookOrbit, liseur-sync, an empty-library starter catalog list, or a custom OPDS endpoint. Series group by reading order and show progress and missing volumes.
3. **Position, annotation, and status synchronization.** Persisted page turns move through a background worker and foreground invalidation. A few servers carry exact positions; others carry enough progression to reopen near the right place. Finished status, highlights, notes, bookmarks, and selected statistics travel where each server supports them.
4. **Reading companion and vocabulary builder.** Companion profiles and story recaps come from passages before a selection. Vocabulary words capture their passage context, drill with spaced repetition, export to Anki, and sync with a liseur-sync account.
5. **Read-aloud and translation.** Text-to-speech finds place inside long elements, and sentences can repeat or skip whole paragraphs. Translation can use Android’s system translator, a user-provided endpoint, a locally hosted server, or Play-only Gemini. Translation caches sit on the device unless a full-page result is explicitly kept.

**Section sources**
- [README.md:26-118](file://README.md#L26-L118)
- [docs/PRIVACY.md:1-120](file://docs/PRIVACY.md#L1-L120)

## Architecture Overview
The reading experience layers a provider-agnostic library model over per-provider clients and a shared renderer. Network operations are explicit and opt-in, so adding or removing a provider does not automatically widen network access.

```mermaid
graph TB
    Reader["Reader UI<br/>Selection, dictionary, notes, read aloud"]
    Library["Library UI<br/>Shelves, series, remote catalogs"]
    Settings["Settings & Backup"]
    Renderer["EPUB renderer<br/>Themes, typography, pagination"]
    Sync["Position, annotation, statistics sync"]
    Providers["calibre-web · Komga · BookOrbit · liseur-sync · Custom OPDS · Drive · Hardcover"]
    Services["Translation · Read aloud · Companion · Vocabulary"]
    LocalStore["Room databases & private storage"]

    Library --> Providers
    Library --> Renderer
    Reader --> Renderer
    Reader --> Sync
    Reader --> Services
    Sync --> Providers
    Providers --> LocalStore
    Services --> LocalStore
    Settings --> LocalStore
    Settings --> Providers
```

[No diagram sources needed since this diagram shows conceptual component boundaries rather than specific method calls.]

## Detailed Component Analysis
This introduction focuses on scope, flavor policy, and where to find deeper technical decisions. Implementation details belong in `docs/adr/`, `docs/fork/`, and developer documentation.

### What this fork provides
Fork-only capabilities are listed in the change index with their current state and connection points. Examples include MoxhiMT on-device translation, keyword search translation, network novels through `mywebnovel`, pretranslation, editable-text cleanup, a faster speed slider for read aloud, GitHub-based self updates, and text import into EPUB. Each item in that table points to a `docs/fork/<name>.md` file containing purpose, build steps, test coverage, removal instructions, and limits.

**Section sources**
- [MY_CHANGES.md:95-120](file://MY_CHANGES.md#L95-L120)
- [MY_CHANGES.md:1-94](file://MY_CHANGES.md#L1-L94)

### Distribution flavors at a glance
Both distributions share the application namespace, compiled API level, database schemas, and most feature code. The important differences are packaged separately.

| Aspect | `foss` | `play` |
|---|---|---|
| Primary audience | F-Droid and direct GitHub release | Google Play |
| Reporting SDK | Not included | Included and enabled by default |
| Translation options | System translator, LibreTranslate-style endpoint, Gemini via endpoints configured by the user | Same plus on-device ML Kit translation |
| Read aloud voices | Device TTS and user-entered endpoints | Includes Gemini voices |
| Reading tracker | None beyond shared progress | Hardcover reading and rating/review support |
| Book servers | calibre-web, Komga, BookOrbit, liseur-sync, Google Drive, custom OPDS | Same |
| Location in source | Under `main` and `foss` | Additional logic under `app/src/play/` and `app/src/testPlay/` |

The default flavor is `play`; `assembleRelease` and `assembleDebug` still build both. `devOptimized` reuses debug rules but enables shrinking and applies additional ProGuard rules for smaller transfers.

**Section sources**
- [app/build.gradle.kts:154-165](file://app/build.gradle.kts#L154-L165)
- [app/build.gradle.kts:149-170](file://app/build.gradle.kts#L149-L170)
- [DEVELOPER.md:20-45](file://DEVELOPER.md#L20-L45)

### Getting started orientation
New readers and developers should begin here rather than in individual modules:

- Install the correct flavor: `dev` for side-by-side testing, `assembleFossRelease` for F-Droid/GitHub artifacts, and `bundlePlayRelease` for the Play bundle.
- Explore the README first, then `DEVELOPER.md` for Gradle commands, the dev build, signing, and screenshots workflow.
- Study the Reading Experience section through the README description and the full screenshot gallery.
- Review privacy implications before enabling translation, read aloud, or sync.
- Track consequential design choices through the ADR links below.

**Section sources**
- [README.md:1-118](file://README.md#L1-L118)
- [DEVELOPER.md:20-100](file://DEVELOPER.md#L20-L100)

### High-level screenshots
`docs/SCREENSHOTS.md` collects home, library, reading, settings, dark mode, widgets, tablet columns, translation, marks, stats, and companion views. Start there when you want to see features without running the emulator.

**Section sources**
- [docs/SCREENSHOTS.md:1-186](file://docs/SCREENSHOTS.md#L1-L186)

### Privacy stance in one line
Liseur has no ads and no mandatory Liseur account, but some networks may be required depending on chosen features: usage reporting and proprietary translation services are enabled by default only on Google Play, while every other network contact comes from a catalog, server, translator, or read-aloud endpoint that you configure.

**Section sources**
- [docs/PRIVACY.md:1-100](file://docs/PRIVACY.md#L1-L100)

### Consequential architecture decisions to explore
Three early ADRs define decisions whose consequences appear throughout the codebase:

| ADR | Decision | Why it matters for newcomers |
|---|---|---|
| 10 — Translation on selection | Add Translate to the selection popup pointing at an explicitly entered endpoint | Extends the network surface only when configured; no hidden default translator |
| 15 — Custom server | Combine an OPDS catalog address with an optional KOReader sync address | Allows any known or unknown catalog to join the book stack while separating data cataloging from position sync |
| 23 — Position sync versus Whispersync | Measure sync quality against Kindle expectations per provider kind | Keeps marketing and settings wording honest about exact positioning versus approximate progression |

**Section sources**
- [docs/adr/0010-translation-on-selection.md:1-55](file://docs/adr/0010-translation-on-selection.md#L1-L55)
- [docs/adr/0015-custom-server.md:1-200](file://docs/adr/0015-custom-server.md#L1-L200)
- [docs/adr/0023-position-sync-versus-whispersync.md:1-139](file://docs/adr/0023-position-sync-versus-whispersync.md#L1-L139)

## Dependency Analysis
Top-level plugin setup uses AGP, Kotlin Compose compiler, and KSP. Flavor logic and build-type variants live in the app module; the repository root file only registers plugins conditionally.

```mermaid
graph TB
    Root["Root build.gradle.kts<br/>Plugin registration"]
    App["app/build.gradle.kts<br/>Android flavor dimensions,<br/>dev/devOptimized types,<br/>release signing"]
    Docs["Documentation<br/>README, DEVELOPER, SCREENSHOTS, PRIVACY, ADRs"]

    Root --> App
    App --> Docs
```

**Diagram sources**
- [build.gradle.kts:1-8](file://build.gradle.kts#L1-L8)
- [app/build.gradle.kts:154-170](file://app/build.gradle.kts#L154-L170)

**Section sources**
- [build.gradle.kts:1-8](file://build.gradle.kts#L1-L8)
- [app/build.gradle.kts:30-80](file://app/build.gradle.kts#L30-L80)

## Performance Considerations
Useful guidance for newcomers avoids implementation depth:

- Prefer the `dev` build type when reinstalling over a physical device; it installs beside the production app instead of replacing library data.
- Choose `devOptimized` only when transfer size matters more than preserving exact debug behavior.
- Keep unit tests focused on new feature modules; large changes across shared code should also exercise `foss` and `play` test sources because their compile graphs differ.
- Remember that the Play flavor compiles extra libraries and possibly larger native assets; keep feature additions behind clear feature toggles.
- Avoid assumptions about offline translation or read-aloud availability on every device until the capability is checked.

[No sources needed since this section provides general guidance rather than analyzing specific code blocks.]

## Troubleshooting Guide
Before debugging runtime behavior, confirm the artifact you installed:

1. Check whether you are running the official `com.chmouel.liseur.fork` build or the side-by-side `.dev` build.
2. Verify the selected flavor produced the APK or AAB you intended.
3. Inspect the relevant logs using the `dev-logcat` helper when working with the `.dev` build.
4. If translation, read aloud, or drive sync behaves unexpectedly, distinguish provider configuration from app code by reviewing `docs/POSTHOG.md` and the feature detail under `docs/fork/`.
5. For reporting questions, consult `docs/PRIVACY.md` and notice that distribution-specific telemetry lives in the Play artifact only.

**Section sources**
- [DEVELOPER.md:20-100](file://DEVELOPER.md#L20-L100)
- [docs/PRIVACY.md:1-120](file://docs/PRIVACY.md#L1-L120)

## Conclusion
This fork keeps Liseur's core strengths — precise EPUB rendering, flexible multi-provider libraries, sentence-aware reading position sync, notebook vocabulary work, read-aloud controls, and user-configured translation — while isolating experimental work under `my*` modules and flavor-specific `play` code. New readers should start with the README and screenshots; developers should read the flavor configuration next, then choose the appropriate guide among `DEVELOPER.md`, `docs/SCREENSHOTS.md`, and the ADRs for position sync, selection translation, and custom servers.