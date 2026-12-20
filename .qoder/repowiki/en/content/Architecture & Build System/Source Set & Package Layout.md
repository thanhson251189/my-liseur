# Source Set & Package Layout

<cite>
**Referenced Files in This Document**
- [BookOrbitAnnotationSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationSync.kt)
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [LibrarySyncSwitchCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt)
- [LiveSyncConnector.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt)
- [SpeechService.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechService.kt)
- [ServerKeys.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ServerKeys.kt)
- [TranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt)
- [AccountTranslationClears.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/AccountTranslationClears.kt)
- [SavedTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt)
- [VocabularyDao.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt)
- [StoryController.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt)
- [RecapScheduler.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt)
- [CodexStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt)
- [CompanionService.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionService.kt)
- [ReadingCheckpoints.kt](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ListeningCheckpoints.kt)
- [ReportedServerType.kt](file://app/src/main/kotlin/com/chmouel/liseur/insights/ReportedServerType.kt)
- [UsageReporting.kt](file://app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt)
- [BilingualColors.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt)
- [TextFixManagerScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixManagerScreen.kt)
- [QtSettingsRows.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtSettingsRows.kt)
- [MoxhiPreferences.kt](file://app/src/main/kotlin/com/chmouel/mymoxhimt/MoxhiPreferences.kt)
- [ImportController.kt](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt)
- [WebNovelScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelScreen.kt)
- [MyUpdateController.kt](file://app/src/main/kotlin/com/chmouel/liseur/myupdate/MyUpdateController.kt)
- [MyReadAloudSpeed.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytts/MyReadAloudSpeed.kt)
- [BookDetails.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/BookDetails.kt)
- [SeriesPicker.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesPicker.kt)
- [WorkIdentifiers.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt)
- [ADR-0080 BookOrbit annotation sync](file://docs/adr/0080-bookorbit-annotation-sync.md)
- [ADR-0078 Google Drive sync](file://docs/adr/0078-google-drive-sync.md)
- [com.chmouel.liseur.data.db.LiseurDatabase 1.json](file://app/schemas/com.chmouel.liseur.data.db.LiseurDatabase/1.json)
- [com.chmouel.liseur.data.db.LiseurDatabase 91.json](file://app/schemas/com.chmouel.liseur.data.db.LiseurDatabase/91.json)
- [com.chmouel.liseur.companion.CompanionDatabase 5.json](file://app/schemas/com.chmouel.liseur.companion.CompanionDatabase/5.json)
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

The Liseur application is organized as one Android module with a large `main` source set plus several Gradle source-set partitions. Top-level Kotlin packages under `app/src/main/kotlin/com/chmouel/liseur/` map closely to features rather than strict UI/screen boundaries: reader, data persistence and remote clients, position/library synchronization, text-to-speech, translation, spaced vocabulary review, AI companion support, audiobook handling, read-aloud feature entry points, provider factories, usage reporting, and flavor-specific extensions. A small framework-free domain package holds pure models and merge/export logic.

This document provides:
- A navigation-friendly map from each major package to its public responsibilities and representative classes.
- The `app/src/{foss,play,dev,test,testFoss,testPlay}` partitioning model and `app/schemas/` Room export layout.
- Naming conventions used for repositories, DAOs, entities, settings objects, coordinators, clients, stores, speech engines, and services.
- Key Application Design Records that govern behaviour, especially BookOrbit annotation sync and Google Drive library sync.
- Known architectural gaps, particularly the very large `ui/` screen surface and the unusually broad reader package.

## Project Structure

```mermaid
graph TB
    subgraph Main["Main application package"]
        Reader["reader<br/>rendering, navigator moves, selection, annotations, focus mode,<br/>audiobook reader, typography, presence"]
        Data["data<br/>database entities, DAOs, remote clients, per-source repositories"]
        Sync["sync<br/>position and library coordination"]
        TTS["tts<br/>speech engine, playback queue, server keys"]
        Translate["translate<br/>page translation cache, saved translations, account clearing"]
        Vocabulary["vocabulary<br/>spaced repetition staging"]
        Companion["companion<br/>codex extractor, profiles, story controller, recap scheduler"]
        ReadAloud["readaloud<br/>listen checkpoints and reporters"]
        Providers["providers<br/>library backend factory and reading tracker"]
        Insights["insights<br/>usage reporting and server type enum"]
        ForkFeatures["mytextfix, myqt, mymoxhimt, myimport, mywebnovel,<br/>mypretranslate, myupdate, mytts"]
        Domain["domain<br/>framework-free core models"]
    end

    subgraph Schemas["Room exports"]
        MainSchema["LiseurDatabase<br/>versions 1–91"]
        CompanionSchema["CompanionDatabase<br/>versions 1–5"]
        OtherDbs["Drive, Hardcover,<br/>Quotes, Translation, TextFix, WebNovel"]
    end

    Reader --> Data
    Reader --> Sync
    Reader --> Translate
    Reader --> TTS
    Reader --> Companion
    Sync --> Data
    Translate --> Data
    TTS --> Data
    Companion --> Data
    Vocabulary --> Data
    Providers --> Data
    Fss["flavor packages foss/play"] --> Providers
    Play["Google Drive, Hardcover, PostHog<br/>Gemini translation/TTS"] --> Providers
    Schemas --> Data
```

**Diagram sources**
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
- [CodeOfConduct.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationSync.kt)
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [ADR-0080 BookOrbit annotation sync](file://docs/adr/0080-bookorbit-annotation-sync.md)

The top-level package layout is described below by responsibility. Representative classes come directly from those package namespaces and should be used as reference points when navigating the codebase.

### Package Responsibility Map

| Package | Responsibility | Representative classes |
|---|---|---|
| `reader/` | Rendering integration, EPUB interaction, navigator movement, selection handling, annotations, footnotes, search, focus mode, page swaps, typography configuration, reading presence, audiobook reader, and read-aloud and translation entry hooks into the reader. | `ReaderActivity`, `ReaderViewModel`, `ReaderScreen`, `NavigatorMoves`, `SelectionBlock`, `SelectionEvents`, `SelectionExtension`, `SelectionEdgeDrag`, `SelectionText`, `SelectionHandleFix`, `SelectionLookupGesture`, `AudiobookReader`, `PageSwaps`, `SpokenPassage`, `ReaderNarrateEntry`, `ReaderReadAloud`, `FocusPageBlur`, `WideContentFit`, `UserFontResources`, `ScrolledPage`, `PublicationContext`, `ReflowScope`, `ResourceAddress`, `OpenBookHandle`, `LinkTaps`, `ImageAtPoint`, `HeadingTableOfContentsOpening`, `EndpaperContinuation`, `SourcePeek`, `NightImageDim`, `PageColorScheme`, `PositionSaveDecision`, `FurthestPositionCapture`, `IssuedMoves`, `ViewedNavigator`, `ReaderNavigatorListener`, `Reimmersion`, `ReimmersionKt`, `SpokenMarkTaps`, `DictionarySelection`, `ReadAloudAway`, `ReaderTranslateEntry`, `ReaderTranslateMenu`, `TranslatedPages`, `ClearTranslationsDialog`, `SentenceTokenizer`, `SelectionEdgeDrag` |
| `data/` | Database entities, DAOs, network availability, client abstractions, and per-source repositories including calibre-web, komga, bookorbit, opds, kosync, Google Drive, and Hardcover local/state storage. | `LiseurDatabase`, `Book`, `BookMetadata`, `BookReadingMode`, `BookTypography`, `BookScreen`, `BookAiPreferences`, `BookAnnotation`, `ReadingProgress`, `ReadingSession`, `RemoteServer`, `RemoteStats`, `BookEvaluation`, `BookMetadataOverride`, `GlossaryEntry`, `KosyncMissingDocument`, `KosyncPeer`, `WorkIdentity`, `StarterCatalogProgress`, `SyncPeerState`, `UploadRefusal`, `FurthestPosition`, `VocabularySync`, `AnnotationSync`, `book/calibre/*`, `bookorbit/*`, `drive/*`, `hardcover/*` |
| `sync/` | Reading-position coordinator, background sync work, publisher-based live updates, composite/routed sync strategies, and library-sync switching coordination. | `PositionSyncCoordinator`, `PositionSyncWorker`, `ReadingPositionPublisher`, `LiveSyncConnector`, `LibrarySyncBackend`, `LibrarySyncSwitchCoordinator` |
| `tts/` | Speech engine selection, voice resolution, playback targets, sleep timers, server presets, speech language mapping, audio formats, media controls, and server key storage. | `SpeechService`, `DeviceSpeechService`, `OpenAiSpeechService`, `GradiumTts`, `VoiceResolver`, `VoiceWait`, `LanguageResolver`, `AudioFormats`, `PlaybackTargets`, `ChapterTarget`, `SpeechLocalNetworkPrompt`, `SleepTimer`, `ServerKeys`, `ApiKeyStore`, `KeyCommits`, `ReadAloudMediaControls`, `ReadAloudControllerPolicy`, `SpeechContext`, `VoiceLabel`, `SpeechAudio`, `SchemaEnum` |
| `translate/` | Page translation cache, saved translations, whole-book translation, translation requests, prompt generation, error reporting, account-clearing semantics, and translation setup flow. | `TranslationService`, `DeviceTranslationService`, `ServerTranslationService`, `OpenAiChatClient`, `WholeBookTranslation`, `WholeBookTranslationService`, `WholeBookPreparation`, `WholeBookPreview`, `WholeBookTranslations`, `PageTranslationStart`, `PageTranslationModes`, `PageTranslationBar`, `SavedTranslations`, `AccountTranslationClears`, `KeptTranslations`, `TranslationRequests`, `TranslationPrompt`, `TranslationLanguages`, `Thinking`, `ChatCacheDiagnostics`, `ServerTranslationOptions`, `BookFacts`, `BookTranslationPreferences`, `BookTranslationPreview`, `TranslationAdmissions`, `TranslationSetupSheet`, `TranslationError`, `PassageReporter`, `SentenceRequest`, `TranslationContext`, `TranslationHttp`, `PreTranslateEngine`, `PreTranslateController`, `PreTranslatePlan`, `PreTranslatePreferences`, `PreTranslateReaderHooks`, `PreTranslateUi`, `SessionFallbackPageTranslationCache` |
| `vocabulary/` | Vocabulary review deck, recall colors, activity entry point, DAO, and sync staging records. | `VocabularyActivity`, `SwipeDeck`, `RecallColors`, `VocabularyDao`, `VocabularySync` |
| `companion/` | Codex extraction/index/store/prompt, character profile pages and summaries, publication catalog construction, investigation, resource outline, notes, server connection, sheet/settings screens, view-model store, story controller, and recap scheduling. | `CompanionService`, `ServerCompanionService`, `CompanionServer`, `CodexExtractor`, `CodexIndex`, `CodexStore`, `CodexViewModel`, `CodexSheet`, `CompanionPrompt`, `CharacterPage`, `Story`, `StoryTab`, `StoryController`, `StorySummaries`, `Investigation`, `Passage`, `PassageCatalogBuilder`, `PublicationCatalog`, `PublicationCodexSource`, `Recap`, `RecapScheduler`, `ResourceOutline`, `CompanionNotes`, `CompanionStore`, `CompanionLookups`, `CompanionFailureView`, `CompanionSettingsScreen`, `CompanionSheet`, `Reimmersion`, `CharacterProfile*` |
| `audiobook/` | Audiobook file discovery, storage selection, content placement, and timeline positioning. | Audiobook discovery, storage adapter, placement helper, timeline mapper |
| `readaloud/` | Read-aloud feature extension, listening checkpoint tracking, paused-listening state, and read-aloud reporter. | `ReadingCheckpoints`, `PausedListening`, `ReadAloudReporter` |
| `providers/` | Library sync backend factory, reading tracker, service account selection, server connection entry, and settings pickers. | `LibrarySyncBackendFactory`, `ReadingTracker`, `ServiceAccounts`, `ServerConnections`, `ServicePicker` |
| `insights/` | Usage reporting hook, reported server type enumeration, device identity, crash reporting, and reporting settings. | `UsageReporting`, `ReportedServerType` |
| `bilingualcolors/` | Bilingual reading color overrides and their settings row. | `BilingualColors`, `BilingualColorSettings` |
| `mytextfix/` | Local text cleanup rules, container, HTML handling, transfer format, junk detection, preference store, and manager screen. | `TextFixContainer`, `TextFixData`, `TextFixEngine`, `TextFixFeature`, `TextFixHtml`, `TextFixManagerScreen`, `TextFixPreferences`, `TextFixTransfer`, `TextFixStore`, `JunkDetect`, `TextFixRuleDialog` |
| `myqt/` | Qt-based translator binary, dict access, language numbering rules, preferences, translation service, and settings rows. | `QtEngine`, `QtLuatNhan`, `QtNumberRules`, `QtPreferences`, `QtTranslationService`, `QtBinaryDict`, `QtSettingsRows` |
| `mymoxhimt/` | Moxhi beam search, benchmark, config/context, dialogue handling, download service, glossary, model files/onnx tokenizer/polish converter, simplified container, settings, translation service, model store, comparison, and reader hooks. | `MoxhiBeamSearch`, `MoxhiBenchmark`, `MoxhiConfig`, `MoxhiContext`, `MoxhiDialogueText`, `MoxhiDownloadService`, `MoxhiGlossary`, `MoxhiModelFiles`, `MoxhiOnnxTranslator`, `MoxhiPolish`, `MoxhiPreferences`, `MoxhiTextConverter`, `MoxhiTokenizer`, `MoxhiCompare`, `MoxhiModelStore`, `MoxhiSimplifiedContainer`, `MoxhiSettingsRows`, `MoxhiTranslationService`, `MoxhiReaderHooks`, `PageTranslationRefresh` |
| `myimport/` | TXT/Markdown/HTML importer, chapter splitter, metadata detection, document parser, EPUB builder, controller, cleaner, decoder, models, and main screen. | `ImportController`, `ImportTextDecoder`, `ImportChapterSplitter`, `ImportDocumentParser`, `ImportEpubBuilder`, `ImportCleaner`, `ImportModels`, `ImportScreen` |
| `mywebnovel/` | Web novel sources (Piaotia, Sudugu520, Txt520), downloader, Epub builder, container, feature flag, models, datastore, throttle, HTTP client, detail and settings screens, display translator, query translator, dialogs, and entry point. | `WebNovelScreen`, `WebNovelSourceRegistry`, `WebNovelDownloader`, `WebNovelEpubBuilder`, `WebNovelContainer`, `WebNovelFeature`, `WebNovelModels`, `WebNovelData`, `WebNovelPreferences`, `WebNovelThrottle`, `WebNovelHttp`, `WebNovelQueryTranslator`, `WebNovelDetailScreen`, `WebNovelDisplayTranslator`, `WebNovelDialogs`, `WebNovelSettingsSheet`, `PiaotiaSource`, `Sudugu520Source`, `Txt520Source` |
| `mypretranslate/` | Pre-translation engine, service, controller, plan, preferences, reader hooks, UI, and session fallback cache. | `PreTranslateEngine`, `PreTranslateService`, `PreTranslateController`, `PreTranslatePlan`, `PreTranslatePreferences`, `PreTranslateReaderHooks`, `PreTranslateUi`, `SessionFallbackPageTranslationCache` |
| `myupdate/` | Custom fork version check, update UI, update preferences, and update controller. | `MyForkVersion`, `MyUpdateUi`, `MyUpdatePreferences`, `MyUpdateController` |
| `mytts/` | My-tweaked read-aloud speed override applied into the shared speech pipeline. | `MyReadAloudSpeed` |
| `domain/` | Framework-independent models and operations for book details, fingerprinting, backup, export, series management, library filters/layout/search/shelf/sort, reading stats, position merging, dictionary URLs, metadata sanitization, notebook export, personal evaluations, and work identifiers. | `BookDetails`, `BookExport`, `BookFingerprint`, `Fold`, `HeadingTableOfContents`, `LibraryFilters`, `LibraryLayout`, `LibrarySearch`, `LibraryShelf`, `LibrarySort`, `MetadataSanitizer`, `NotebookExport`, `PersonalEvaluation`, `ReadingPositionBackup`, `ReadingSessionClock`, `ReadingStateMerge`, `ReadingStats`, `ResumeDecision`, `Series`, `SeriesCompletion`, `SeriesExtras`, `SeriesMetadata`, `SeriesOrder`, `SeriesPicker`, `SeriesShelf`, `SessionBackup`, `StatsChart`, `StatsRange`, `StatsUnion`, `SwappedFile`, `TranslationBackup`, `VocabularyMerge`, `WiktionaryEditions`, `WorkIdentifiers`, `AnnotationBackup`, `CompanionBackup`, `DictionaryUrl`, `ForegroundSyncPolicy` |

**Section sources**
- [BookOrbitAnnotationSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitAnnotationSync.kt)
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [StoryController.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt)
- [RecapScheduler.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt)
- [CodexStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt)
- [CompanionService.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionService.kt)
- [ReadingCheckpoints.kt](file://app/src/main/kotlin/com/chmouel/lisezr/readaloud/ListeningCheckpoints.kt)
- [ReportedServerType.kt](file://app/src/main/kotlin/com/chmouel/liseur/insights/ReportedServerType.kt)
- [UsageReporting.kt](file://app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt)
- [BilingualColors.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt)
- [TextFixManagerScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixManagerScreen.kt)
- [QtSettingsRows.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtSettingsRows.kt)
- [MoxhiPreferences.kt](file://app/src/main/kotlin/com/chmouel/mymoxhimt/MoxhiPreferences.kt)
- [ImportController.kt](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt)
- [WebNovelScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelScreen.kt)
- [MyUpdateController.kt](file://app/src/main/kotlin/com/chmouel/liseur/myupdate/MyUpdateController.kt)
- [MyReadAloudSpeed.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytts/MyReadAloudSpeed.kt)
- [BookDetails.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/BookDetails.kt)
- [SeriesPicker.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesPicker.kt)
- [WorkIdentifiers.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt)

## Core Components

### Data layer

The central persistence component is `LiseurDatabase`. Its exported schema folders show a steadily evolving Room database: the main app schema exists under `app/schemas/com.chmouel.liseur.data.db.LiseurDatabase/` and currently includes versions through `91.json`, meaning migration and schema compatibility are explicit. Supporting databases include `CompanionDatabase`, `QuotesDatabase`, `DriveSyncDatabase`, `HardcoverDatabase`, `TextFixDatabase`, and `TranslationCacheDatabase`, each in its own versioned schema folder.

Representative `data/db` types include `Book`, `BookMetadata`, `BookReadingMode`, `BookTypography`, `BookScreen`, `BookAiPreferences`, `BookAnnotation`, `ReadingProgress`, `ReadingSession`, `RemoteServer`, `RemoteStats`, `BookEvaluation`, `BookMetadataOverride`, `GlossaryEntry`, `KosyncMissingDocument`, `KosyncPeer`, `WorkIdentity`, `StarterCatalogProgress`, `SyncPeerState`, `UploadRefusal`, `FurthestPosition`, `VocabularySync`, and `AnnotationSync`.

Per-source repository groups exist under `data/calibre`, `data/bookorbit`, `data/drive`, and `data/hardcover`, with shared transport helpers such as canonical JSON and network availability.

**Section sources**
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
- [com.chmouel.liseur.data.db.LiseurDatabase 1.json](file://app/schemas/com.chmouel.liseur.data.db.LiseurDatabase/1.json)
- [com.chmouel.liseur.data.db.LiseurDatabase 91.json](file://app/schemas/com.chmouel.liseur.data.db.LiseurDatabase/91.json)
- [com.chmouel.liseur.companion.CompanionDatabase 5.json](file://app/schemas/com.chmouel.liseur.companion.CompanionDatabase/5.json)

### Position and library synchronization

`sync/` owns cross-device consistency. `PositionSyncCoordinator` coordinates position changes, flushes pending updates, merges incoming positions, and participates in latest-position decisions. `PositionSyncWorker` carries periodic or triggered sync tasks off the main thread. `ReadingPositionPublisher` exposes position updates to interested consumers without forcing callers to know every backend. `LiveSyncConnector` keeps open connectors alive when an active library is chosen. `LibrarySyncBackend` is the abstraction used by `LibrarySyncSwitchCoordinator` so the chosen provider can change without rewriting reader-facing call sites.

**Section sources**
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [LiveSyncConnector.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt)
- [LibrarySyncSwitchCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt)

### Text-to-speech and narrate entry points

`tts/` is the speech platform boundary. `SpeechService` expresses what other packages require; concrete implementations include device synthesis, OpenAI-compatible servers, and third-party integrations. `VoiceResolver` maps configured voices to available options. `ChapterTarget`, `SleepTimer`, `ReadAloudMediaControls`, `SpeechAudio`, `Mp3Pcm`, `WavPcm`, and playback policy types form the queue and delivery chain. `ServerKeys.kt` and `ApiKeyStore.kt` hold configuration-sensitive tokens and related commit behaviour.

**Section sources**
- [SpeechService.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechService.kt)
- [ServerKeys.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ServerKeys.kt)

### Translation services and account clearing

`translate/` separates translation orchestration, request composition, prompt design, language lists, HTTP transport, caching, whole-book flows, device-local services, server-backed services, UI scaffolding, and clearing semantics. `TranslationService` is the common entry point, while `AccountTranslationClears.kt` defines how clearing an account propagates through saved translations and the backing cache. `SavedTranslations.kt` represents persistent cached results for later retrieval or export.

**Section sources**
- [TranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt)
- [AccountTranslationClears.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/AccountTranslationClears.kt)
- [SavedTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt)

### Spaced vocabulary

`vocabulary/` centers on a swipe-deck review flow backed by `VocabularyDao` and `VocabularySync` staging records. The package keeps presentation, decision coloring, and persistence staging near each other rather than scattering them across `data/` and UI packages.

**Section sources**
- [VocabularyDao.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt)

### Companion AI

`companion/` manages extraction of publication passages, codex indexing and storage, prompt composition, character profile summaries, investigation views, resource outlines, notes, server setup, settings screens, view-model lifecycle, story progression tabs, and recap scheduling. `StoryController` drives narrative state changes requested from reader-side actions, while `RecapScheduler` decides when recaps are generated. `CodexStore` abstracts where index entries and generated summaries are persisted.

**Section sources**
- [StoryController.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt)
- [RecapScheduler.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt)
- [CodexStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt)
- [CompanionService.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionService.kt)

### Flavor extensions

`foss` and `play` contain same-named factory entry points and flavor-only implementations for features such as translation providers, TTS engines, reading trackers, usage reporting, and library sync backends. `play` additionally contains Google Drive sync and Hardcover modules. `dev` contributes debug-friendly resources. `test`, `testFoss`, and `testPlay` extend test suites per variant, allowing flavor-dependent tests without duplicating production code.

**Section sources**
- [ADR-0080 BookOrbit annotation sync](file://docs/adr/0080-bookorbit-annotation-sync.md)
- [ADR-0078 Google Drive sync](file://docs/adr/0078-google-drive-sync.md)

## Architecture Overview

```mermaid
sequenceDiagram
    participant Reader as "reader package"
    participant Coordinator as "sync/PositionSyncCoordinator"
    participant Publisher as "sync/ReadingPositionPublisher"
    participant Connector as "sync/LiveSyncConnector"
    participant Data as "data/*"
    participant Server as "Selected library backend"

    Reader->>Coordinator: "reading progress changes"
    Coordinator->>Data: "write local position"
    Coordinator->>Publisher: "publish latest position"
    Publisher->>Connector: "notify active connector"
    Connector->>Server: "push position according to selected backend"
    Server-->>Coordinator: "remote agreement or conflict"
    Coordinator->>Data: "merge result into local tables"
```

**Diagram sources**
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [LiveSyncConnector.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt)

The reader does not implement low-level backend protocol handling itself. Instead, it delegates navigator movement and position changes to reader-specific state holders, which communicate with synchronization services. Those services write to `data/` and delegate upstream connectivity to the currently selected backend, represented at a higher level by `sync/LibrarySyncBackend` and resolved at runtime by provider and flavor factories.

```mermaid
classDiagram
    class PositionSyncCoordinator {
        +recordProgress()
        +flushPending()
        +applyIncomingPosition()
    }

    class ReadingPositionPublisher {
        +observePositions()
        +emit(position)
    }

    class LiveSyncConnector {
        +keepAlive()
        +disconnect()
        +onBackendChanged()
    }

    class LibrarySyncBackend {
        <<interface>>
        +latestPosition()
        +receivePosition()
    }

    class ProviderFactory {
        <<interface>>
        +createLibraryBackend()
    }

    PositionSyncCoordinator --> ReadingPositionPublisher : "uses"
    ReadingPositionPublisher --> LiveSyncConnector : "notifies"
    LiveSyncConnector ..|> LibrarySyncBackend : "delegates to"
    ProviderFactory ..|> LibrarySyncBackend : "constructs"
```

**Diagram sources**
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [LiveSyncConnector.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt)
- [LibrarySyncSwitchCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt)

## Detailed Component Analysis

### reader package

The reader package contains roughly 49 Kotlin files that span rendering behavior, navigator movement, selection gestures, annotation editing, spoken passage marking, search, focus mode, page swapping, font handling, color scheme computation, reading presence, and entry points for translation and narration. Because these responsibilities are tightly coupled around a single rendered publication, splitting them further would often re-create cohesion problems elsewhere. Treat the package as one cohesive domain, but name individual responsibilities clearly:

- Navigator behavior: `NavigatorMoves`, `ViewedNavigator`, `ReaderNavigatorListener`, `IssuedMoves`.
- Selection and lookup: `SelectionBlock`, `SelectionEvents`, `SelectionExtension`, `SelectionEdgeDrag`, `SelectionHandleFix`, `SelectionText`, `SelectionLookupGesture`, `DictionarySelection`.
- Spoken content: `SpokenPassage`, `SpokenMarkTaps`, `ReadAloudAway`, `ReaderNarrateEntry`, `ReaderReadAloud`.
- Presentation and formatting: `WideContentFit`, `PageColorScheme`, `UserFontResources`, `NightImageDim`, `ScrolledPage`, `PageSwaps`.
- Resource and navigation aids: `ResourceAddress`, `OpenBookHandle`, `LinkTaps`, `ImageAtPoint`, `HeadingTableOfContentsOpening`, `EndpaperContinuation`, `SourcePeek`.
- Session and survival state: `PublicationContext`, `ReflowScope`, `PositionSaveDecision`, `FurthestPositionCapture`, `ReaderPresence`.
- Feature entry surfaces: `ReaderActivity`, `ReaderViewModel`, `ReaderScreen`, `AudiobookReader`, `FocusPageBlur`, `ReaderTranslateEntry`, `ReaderTranslateMenu`, `TranslatedPages`, `ClearTranslationsDialog`.

Place a new gesture, navigator action, spoken-mark rule, or reader-visible page transformation inside this package rather than creating another top-level package. Keep reader-hosted settings mappings and dependency wiring in adjacent conversion layers instead of adding business logic to `data/` or `sync/`.

### data package

The `data` package combines three concerns: entity definitions and DAOs, remote transport/client abstractions, and per-source repository implementations. It also owns shared serialization and network-abstraction utilities.

Recommended placement rules within `data`:
- Entity and DAO files belong in `data/db`.
- Per-provider transports belong in a matching package such as `data/calibre`, `data/bookorbit`, `data/drive`, or `data/hardcover`.
- Cross-cutting clients and abstractions remain at the `data` root only when they have no single logical owner.
- Shared serialization helpers such as `CanonicalJson` belong with the protocols that depend on them rather than next to unrelated business logic.
- Schema migrations must be committed alongside corresponding entity changes because `app/schemas` captures the compiled Room state.

### bookorbit package and ADR-0080

`data/bookorbit/` implements BookOrbit authentication, sessions, catalogue, CFI mapping, EPUB metadata, status sync, position exchange, local candidate resolution, adoption rules, recovery, and annotation synchronization. ADR-0080 documents the accepted design for two-way annotation sync with BookOrbit, including create-once semantics, lost-response settlement, ambiguous-row handling, CFI-text verification, colour mapping, and editor-versus-import conflicts.

Because the ADR explicitly names `BookOrbitAnnotationSync` and the mutex-persisted agreement state under `LiseurDatabase.bookOrbitAnnotationMutex`, new annotation, bookmark, note, status, or CFI-related changes belong under `data/bookorbit/` and must be justified against the existing acceptance criteria.

```mermaid
flowchart TD
    Create["Local annotation create"] --> Persist["Persist baseline<br/>and sent flag"]
    Persist --> Post["POST once"]
    Post --> Response{"Response received?"}
    Response -->|"Yes"| Adopt["Map remote ID"]
    Response -->|"No"| Unresolved["Leave unresolved in agreement table"]
    Unresolved --> Listing["Later listing"]
    Listing --> CheckQuote["Match CFI and quote"]
    CheckQuote -->|"Single match"| Adopt
    CheckQuote -->|"Multiple matches"| Ambiguous["Keep ambiguous"]
    Ambiguous --> Manual["Let reader decide"]
    Adopt --> Draw["Draw locally"]
```

**Diagram sources**
- [BookOrbitAnnotationSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitAnnotationSync.kt)
- [ADR-0080 BookOrbit annotation sync](file://docs/adr/0080-bookorbit-annotation-sync.md)

**Section sources**
- [BookOrbitAnnotationSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitAnnotationSync.kt)
- [ADR-0080 BookOrbit annotation sync](file://docs/adr/0080-bookorbit-annotation-sync.md)

### drive package and ADR-0078

`data/drive/` is a large Play-build-only feature implementing library synchronization over Google Drive’s `appDataFolder`. ADR-0078 establishes the hybrid logical clock, fixed-width counter, canonical JSON fingerprinting, supersession history, causal resolution facts, per-device partitioning, HLC monotonicity, and the difference between content fingerprinting and version fingerprinting. Many of these rules are implemented together in `drive/*` rather than spread into generic `data/` helpers.

When changing library-state representation, version ordering, conflict handling, or wire encoding, consult ADR-0078 first. Do not replace lexicographic string HLC ordering with numeric comparison unless the ADR is updated consistently.

**Section sources**
- [ADR-0078 Google Drive sync](file://docs/adr/0078-google-drive-sync.md)

### sync package

`synchronization` is intentionally narrow. New cross-device behavior usually belongs here only when it affects how reading position or library state is observed, published, scheduled, or switched between backends. Backend-specific protocol logic stays in `data/<provider>`.

- Add a new coordinator when multiple components must react to the same event stream.
- Add a new worker only when work needs deferral, retry, or constraint-based execution.
- Use `ReadingPositionPublisher` for one-to-many consumption without introducing direct coupling between reader and backend.

**Section sources**
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [LiveSyncConnector.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt)
- [LibrarySyncSwitchCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LibrarySyncSwitchCoordinator.kt)

### tts package

`tts/` should continue to express speech capabilities as an internal interface and keep engine-specific HTTP, binary, audio, voice discovery, and key-store logic beside the engine implementation. New TTS providers belong in this package even if they are only activated from `play`.

For a new speech endpoint, add:
- Engine implementation in the same package.
- Voice and language resolution classes if the endpoint has non-default capabilities.
- Persistent key storage beside `ServerKeys` and `ApiKeyStore` when credentials are involved.
- Read-aloud metadata or controller policy only if it changes player behavior.

**Section sources**
- [SpeechService.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/SpeechService.kt)
- [ServerKeys.kt](file://app/src/main/kotlin/com/chmouel/liseur/tts/ServerKeys.kt)

### translate package

`translate/` mixes UI, caching, network requests, language selection, whole-book preparation, prompt templates, diagnostics, device integration, and account-clearing semantics. Its split into smaller feature files is clearer than the monolithic `ui/` package, though it remains one semantic zone.

New translation behavior should be added as a focused file that:
- Uses `TranslationService` as the external API.
- Adds cache or persistence logic next to `SavedTranslations`, `AccountTranslationClears`, or the relevant cache class.
- Adds prompt or request modeling near `TranslationPrompt` or `TranslationRequests`.
- Avoids importing reader screens except through established reader integration entry points such as `ReaderTranslateEntry` and `ReaderTranslateMenu`.

When an account reset removes cloud translations, verify that both the account-scoped view and the local cache contract are updated together.

**Section sources**
- [TranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt)
- [AccountTranslationClears.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/AccountTranslationClears.kt)
- [SavedTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt)

### vocabulary package

`vocabulary/` owns spaced-review state and presentation. Keep flash-card deck behavior, recall-color decisions, DAO calls, and sync staging together. If review state migrates into a larger repository, preserve `VocabularySync` as the staging bridge until all consumers move off it.

**Section sources**
- [VocabularyDao.kt](file://app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyDao.kt)

### companion package

`companion/` covers both user-facing screens and AI processing. Place narrative progression state changes in `StoryController`, summary generation decisions in `RecapScheduler`, extraction/indexing/store logic in `Codex*` classes, and prompt/template contents near `CompanionPrompt`. Character profiles and publication catalogs live beside the output they produce.

Add a new companion capability by following the existing pattern:
- Model in a focused class under `companion/`.
- Add extraction or catalog building in the appropriate `*Catalog` or `*Extractor` class.
- Add persistence in `CodexStore` if it is durable.
- Add prompt or response parsing where the LLM conversation is modeled.

**Section sources**
- [StoryController.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt)
- [RecapScheduler.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/RecapScheduler.kt)
- [CodexStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CodexStore.kt)
- [CompanionService.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionService.kt)

### fork packages under my*

Each fork package is intentionally self-contained:
- `mytextfix/` applies local cleaning rules and presents a rule manager.
- `myqt/` integrates a Qt-based translation binary.
- `mymoxhimt/` integrates ONNX-based Moxhi translation.
- `myimport/` converts imported text formats into EPUBs and adds them to the local library.
- `mywebnovel/` downloads web novels, builds EPUBs, and registers sources.
- `mypretranslate/` prepares and caches pre-translations for later use.
- `myupdate/` checks for custom update channels.
- `mytts/` overrides read-aloud speed.

Add new fork behavior in the matching package and connect only through documented feature factories or routes. Do not scatter fork logic into `ui/`, `reader/`, or `data/` because that makes removal and flavor control harder.

**Section sources**
- [TextFixManagerScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixManagerScreen.kt)
- [QtSettingsRows.kt](file://app/src/main/kotlin/com/chmouel/liseur/myqt/QtSettingsRows.kt)
- [MoxhiPreferences.kt](file://app/src/main/kotlin/com/chmouel/mymoxhimt/MoxhiPreferences.kt)
- [ImportController.kt](file://app/src/main/kotlin/com/chmouel/liseur/myimport/ImportController.kt)
- [WebNovelScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelScreen.kt)
- [MyUpdateController.kt](file://app/src/main/kotlin/com/chmouel/liseur/myupdate/MyUpdateController.kt)
- [MyReadAloudSpeed.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytts/MyReadAloudSpeed.kt)

### domain package

`domain/` contains no Android or framework dependencies. Use it for immutable models, export/import structures, series/book grouping logic, reading statistics aggregates, and merge operations consumed by both UI and data layers. When a class starts depending on Room, HTTP, or compose, move it closer to that concern or create a new thin facade rather than polluting `domain/`.

**Section sources**
- [BookDetails.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/BookDetails.kt)
- [SeriesPicker.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/SeriesPicker.kt)
- [WorkIdentifiers.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/WorkIdentifiers.kt)

## Dependency Analysis

```mermaid
graph LR
    Ui["ui / Screens"] --> Reader["reader/"]
    Reader --> Data["data/"]
    Reader --> Sync["sync/"]
    Reader --> Translate["translate/"]
    Reader --> TTS["tts/"]
    Reader --> Companion["companion/"]
    Reader --> Vocabulary["vocabulary/"]
    Sync --> Data
    Translate --> Data
    TTS --> Data
    Companion --> Data
    Vocabulary --> Data
    Providers["providers/"] --> Data
    Insights["insights/"] --> Data
    Domain["domain/"] --> Data
```

**Diagram sources**
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [UsageReporting.kt](file://app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt)
- [BilingualColors.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt)

Top-level packages depend inward on `data/`, while the framework-free `domain/` package is a leaf used by higher layers. Flavor packages should not duplicate behavior found in `main`; they should supply factories or alternative implementations.

**Section sources**
- [UsageReporting.kt](file://app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt)
- [BilingualColors.kt](file://app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt)

## Performance Considerations

The most performance-relevant structural characteristics visible in this layout are:

- **Room schema growth.** `LiseurDatabase` exports versions up to `91.json`. Adding entities increases schema churn, migration effort, and rollback complexity. Prefer migrating fields rather than recreating tables when possible.
- **Large provider packages.** `data/drive/`, `data/bookorbit/`, and `reader/` contain many related files. Cohesion justifies size here, but unit-testable pieces should be separated from Android-specific IO wherever practical.
- **Background work.** Position and library sync use coordinator/worker patterns. Long-running operations should stay out of the reader dispatch loop.
- **Flavor duplication risk.** `foss` and `play` share many class names. Ensure dependency boundaries prevent runtime confusion and allow each build to compile only its required implementation.

No specific timing measurements are provided in the analyzed paths, so treat this section as general guidance derived from the observed package layout.

## Troubleshooting Guide

Common navigation and maintenance issues:

- **Where did the BookOrbit annotation rule live?** Look in `data/bookorbit/` and validate behavior against ADR-0080. Do not assume missing responses can be replayed without checking the created-in-one-shot guarantee.
- **Why did a position change not reach another device?** Follow the reader → `PositionSyncCoordinator` → `ReadingPositionPublisher` → `LiveSyncConnector` → selected backend path. Verify that the active connector is alive for the current library.
- **Why was a Drive record duplicated or lost?** Check whether ordering uses the hybrid logical clock, whether fingerprints exclude HLC when required, and whether `anc`/`resRefs` were updated during compaction. Consult ADR-0078 before changing wire format or clock math.
- **Why did clearing translations remove more than expected?** Inspect `AccountTranslationClears` and `SavedTranslations`. Account clearance crosses saved cache state and the underlying translation service; changes in one location must be mirrored in the other.
- **Which package owns a new TTS credential?** Put it with the engine that consumes it, normally beside `ServerKeys` and the implementation in `tts/`.
- **Can I put a fork feature into `ui/`?** Only if it is genuinely screen-level behavior. Fork logic should go into the corresponding `my*` package whenever it has import/export, storage, engine, or preference behavior.
- **How do I find database expectations after changing an entity?** Compare the changed code with the most recent exported schema under `app/schemas/com.chmouel.liseur.data.db.LiseurDatabase/` and confirm that migration and tests still pass.

**Section sources**
- [BookOrBitAnnotationSync.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrBitAnnotationSync.kt)
- [PositionSyncCoordinator.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt)
- [LiveSyncConnector.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/LiveSyncConnector.kt)
- [AccountTranslationClears.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/AccountTranslationClears.kt)
- [ADR-0078 Google Drive sync](file://docs/adr/0078-google-drive-sync.md)
- [ADR-0080 BookOrbit annotation sync](file://docs/adr/0080-bookorbit-annotation-sync.md)

## Conclusion

Liesel’s package layout reflects a feature-oriented architecture with clear boundaries around rendering, persistence, synchronization, text-to-speech, translation, vocabulary, companion AI, audiobooks, flavor plugins, and framework-free domain models. The strongest conventions are:

- Repository-style code under `data/`, with per-provider packages for distinct servers.
- `-Dao`, `-Entity`, and `-Database` naming for persistence artifacts.
- `-Client`, `-Repository`, `-Service`, `-Engine`, and `-Controller` naming for behavior owners.
- `-Coordinator` and `-Connector` naming for multi-component orchestration.
- `-Store`, `-Settings`, `-Preferences`, and `-Keys` naming for durable configuration.
- `-Sync` suffix for reconciliation mechanisms and staged sync records.
- ADR-driven changes for major backend contracts, especially BookOrbit annotation sync and Google Drive library sync.
- Flavor extensions supplied through parallel source sets rather than global branching.

The two known gaps are manageable:
- The large `ui/` package contains many screens but should be grouped by feature route rather than treated as a technical destination for any file.
- The `reader/` package is unusually large but internally cohesive; refactoring there should improve cohesion without fragmenting the reading session.

Use this document as a map: start with the responsibility table, then follow naming conventions and ADR references before deciding which package receives a new file.

## Appendices

### Source-set partition guide

| Source set | Purpose | Notable locations |
|---|---|---|
| `main` | Production application package and resources | `com/chmouel/liseur/{reader,data,sync,tts,translate,vocabulary,companion,audiobook,readaloud,providers,insights,bilingualcolors,my*,domain}` |
| `foss` | Free-build implementations and settings | Flavor factories, FOSS usage reporting, FOSS library-sync factory, reading tracker, and settings components |
| `play` | Google Play build extensions | Google Drive sync, Hardcover, PostHog reporting, Gemini translation and TTS, rating prompt |
| `dev` | Development-time resources | Dev icon, strings, colors, XML shortcuts |
| `test` | Shared JVM and Android tests | Test fixtures and utility tests shared by variants |
| `testFoss` | FOSS-build-specific tests | Reporting and crash-report tests |
| `testPlay` | Play-build-specific tests | Drive, Hardcover, insights, providers, translation, TTS, and library tests |

### Room schema organization

All exported schemas are grouped by fully qualified database class:

- `com.chmouel.liseur.data.db.LiseurDatabase` — main app database, versions 1 through 91.
- `com.chmouel.liseur.companion.CompanionDatabase` — companion state database.
- `com.chmouel.liseur.data.quotes.QuoteDatabase` — quotes database.
- `com.chmouel.liseur.drive.DriveSyncDatabase` — Google Drive library sync database.
- `com.chmouel.liseur.hardcover.HardcoverDatabase` — Hardcover local state database.
- `com.chmouel.liseur.mytextfix.TextFixDatabase` — local text-fix rules database.
- `com.chmouel.liseur.mywebnovel.WebNovelDatabase` — web novel local state database.
- `com.chmouel.liseur.translate.TranslationCacheDatabase` — saved translation cache.

When adding entities, place the Room `@Entity` definition in `data/db` or the correct provider package and ensure the corresponding numbered schema file is committed. Older versions must remain readable for migration history.

**Section sources**
- [com.chmouel.liseur.data.db.LiseurDatabase 1.json](file://app/schemas/com.chmouel.liseur.data.db.LiseurDatabase/1.json)
- [com.chmouel.liseur.data.db.LiseurDatabase 91.json](file://app/schemas/com.chmouel.liseur.data.db.LiseurDatabase/91.json)
- [com.chmouel.liseur.companion.CompanionDatabase 5.json](file://app/schemas/com.chmouel.liseur.companion.CompanionDatabase/5.json)