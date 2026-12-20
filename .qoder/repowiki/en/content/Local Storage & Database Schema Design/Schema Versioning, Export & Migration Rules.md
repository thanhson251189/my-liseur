# Schema Versioning, Export & Migration Rules

<cite>
**Referenced Files in This Document**
- [app/build.gradle.kts](file://app/build.gradle.kts)
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
- [CompanionStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt)
- [SavedTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt)
- [TextFixData.kt](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt)
- [WebNovelData.kt](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelData.kt)
- [HardcoverDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt)
- [DriveSyncDatabase.kt](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [MigrationTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt)
- [TranslationCacheMigrationTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/translate/TranslationCacheMigrationTest.kt)
- [DriveSyncMigrationTest.kt](file://app/src/testPlay/kotlin/com/chmouel/liseur/drive/DriveSyncMigrationTest.kt)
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
10. [Contributor Checklist: Changing an Entity](#contributor-checklist-changing-an-entity)

## Introduction
This document explains how Lisezr manages SQLite schema evolution through Android Room, how exported JSON schemas are wired into the build, and what happens when a stored schema mismatches the application code. It covers the eight persistent databases used across main, companion, quotes, Drive sync, Hardcover, text-fix, webnovel, and translation cache features; the `exportSchema` annotation; KSP routing to `app/schemas`; debug-only asset inclusion; auto-migration versus handwritten migrations; where each database factory is declared in `AppContainer`; and why there is no dedicated compatibility test suite that exercises every cross-version upgrade path end-to-end.

The central rule is simple but strict: every change to an entity that adds, renames, or drops a column requires bumping the database `version`, providing an explicit `autoMigrations` entry or a handwritten migration, regenerating the exported JSON files, and verifying that the resulting migration chain still compiles. The repository has one broad forward-compatibility replay for the main database and targeted per-database migration tests for two smaller databases. Everything beyond those tests relies on manual verification.

## Project Structure
Room schema artifacts live outside the Kotlin source tree under `app/schemas`. KSP generates one JSON file per version per database, organized by fully qualified database class name. The build script tells KSP where to write them and registers the directory as assets only for the `debug` variant, so release bundles stay free of the ~100 KB of descriptive JSON that nobody can open from production.

```mermaid
graph TB
    Build["Gradle build<br/>app/build.gradle.kts"]
    KSP["KSP Room processor<br/>room.schemaLocation = app/schemas"]
    MainDb["Main database<br/>com.chmouel.liseur.data.db.LiseurDatabase"]
    ComDb["Companion database<br/>com.chmouel.liseur.companion.CompanionDatabase"]
    QuoteDb["Quote database<br/>com.chmouel.liseur.data.quotes.QuoteDatabase"]
    DriveDb["Drive sync database<br/>com.chmouel.liseur.drive.DriveSyncDatabase"]
    CoverDb["Hardcover database<br/>com.chmouel.liseur.hardcover.HardcoverDatabase"]
    TextDb["Text fix database<br/>com.chmouel.liseur.mytextfix.TextFixDatabase"]
    WebDb["Web novel database<br/>com.chmouel.liseur.mywebnovel.WebNovelDatabase"]
    CacheDb["Translation cache database<br/>com.chmouel.liseur.translate.TranslationCacheDatabase"]
    Schemas["app/schemas/<class>/NN.json"]
    DebugAssets["Debug assets<br/>merged at runtime"]
    Release["Release packaging<br/>schemas excluded"]

    Build --> KSP
    KSP --> Schemas
    MainDb --> Schemas
    ComDb --> Schemas
    QuoteDb --> Schemas
    DriveDb --> Schemas
    CoverDb --> Schemas
    TextDb --> Schemas
    WebDb --> Schemas
    CacheDb --> Schemas
    Schemas --> DebugAssets
    Schemas -.excluded by default.-> Release
```

**Diagram sources**
- [app/build.gradle.kts:307-320](file://app/build.gradle.kts#L307-L320)
- [LiseurDatabase.kt:16-71](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L16-L71)
- [CompanionStore.kt:280-286](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L280-L286)
- [SavedTranslations.kt:376-385](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L376-L385)
- [DriveSyncDatabase.kt:20-36](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L20-L36)
- [HardcoverDatabase.kt:257-268](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt#L257-L268)
- [TextFixData.kt:61-62](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L61-L62)
- [WebNovelData.kt:281-284](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelData.kt#L281-L284)

**Section sources**
- [app/build.gradle.kts:307-320](file://app/build.gradle.kts#L307-L320)

## Core Components
Lisezr uses eight distinct Room databases, each with its own version and export settings. All eight declare `exportSchema = true`, which instructs the KSP compiler to emit a stable JSON representation of every reachable `@Entity` model after each successful compile.

| Database | File | Declared version | Exported versions | Migration style |
|---|---|---:|---:|---|
| Main library database | `LiseurDatabase.kt` | 91 | 1–91 (91 files) | Auto-migrations for 80→81, 88→89, 89→90, 90→91; earlier hand-written migrations |
| Companion recaps and codex | `CompanionStore.kt` | 5 | 1–5 | Hand-written migrations plus generated implementations |
| Quotes from reading history | `data/quotes/QuoteDatabase.kt` | 3 | 1–3 | No explicit migrations |
| Google Drive sync transport | `DriveSyncDatabase.kt` | 8 | 1–8 | Auto-migration for 7→8; earlier hand-written migrations |
| Hardcover tracker | `HardcoverDatabase.kt` | 3 | 1–3 | Auto-migrations for 1→2 and 2→3 |
| Text-fix rules | `TextFixData.kt` | 2 | 1–2 | Hand-written migration adding a regex flag column |
| Webnovel cache | `WebNovelData.kt` | 3 | 1–3 | No explicit migrations |
| Translation cache | `SavedTranslations.kt` | 6 | 1–6 | Hand-written migrations array covering every step |

The main database has accumulated 91 exported schema snapshots, while the feature-scoped databases hold much smaller sets. That distribution reflects both lifetime and coupling: the library database stores books, progress, metadata overrides, annotations, vocabulary, BookOrbit state, and remote-sync counters, whereas the others isolate short-lived or optional functionality behind separate APK code paths and backup boundaries.

**Section sources**
- [LiseurDatabase.kt:16-71](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L16-L71)
- [CompanionStore.kt:280-332](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L280-L332)
- [SavedTranslations.kt:376-476](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L376-L476)
- [TextFixData.kt:61-74](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L61-L74)
- [WebNovelData.kt:281-288](file://app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelData.kt#L281-L288)
- [HardcoverDatabase.kt:257-276](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt#L257-L276)
- [DriveSyncDatabase.kt:20-36](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L20-L36)

## Architecture Overview
Each database factory is responsible for building a single `RoomDatabase` instance, declaring the migration surface, and deciding whether it is built eagerly or deferred until first use. The main database is constructed during container initialization because many repositories immediately request DAO access. Feature-scoped databases such as translations and companion recaps are opened lazily to avoid paying initialization cost on devices that never use the feature. Some small databases, like quotes, also permit destructive fallback instead of upgrading existing data.

```mermaid
sequenceDiagram
    participant App as "Application"
    participant Container as "AppContainer"
    participant Room as "Room Runtime"
    participant DB as "LiseurDatabase"
    participant Repo as "Repository / Use Case"

    App->>Container: create()
    Container->>Room: databaseBuilder(context, LiseurDatabase::class.java, "liseur.db")
    Container->>Room: addMigrations(*LiseurDatabase.MIGRATIONS)
    Room->>DB: onCreate / onUpgrade
    DB-->>Room: current schema number
    Room-->>Container: ready database instance
    Container-->>Repo: provide DAO accessors
    Repo->>DB: select / insert / update
```

**Diagram sources**
- [AppContainer.kt:180-185](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L180-L185)
- [LiseurDatabase.kt:2485-2590](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L2485-L2590)

The container does not store raw database instances everywhere. Repositories receive their DAO objects directly, which keeps the persistence boundary visible in type signatures and makes testing straightforward. The following table summarizes how the database factories relate to consumers.

| Factory | Declaration site | Primary consumer pattern |
|---|---|---|
| Main library database | `AppContainer` eager property | Direct `database.*Dao()` access from repositories |
| Translation cache database | `AppContainer` lazy initializer guarded by file existence | `SavedTranslations` store and page/session fallback caches |
| Companion database | `AppContainer` lazy initializer guarded by feature initialization | `CompanionStore` recap/codex repositories |
| Quote database | `AppContainer` lazy property | `HomeQuotes`, which opens only when the home screen needs quotes |
| Drive sync database | Play-specific source set, referenced through feature factories | Drive sync workers and account/repository classes |
| Hardcover database | Play-specific `HardcoverDatabase.open(...)` | Hardcover reader and sync flow |
| Text-fix database | Feature container in the text-fix package | Rule management UI and book cleanup logic |
| Webnovel database | Web novel feature container | Download, translation cache, and catalog logic |

**Section sources**
- [AppContainer.kt:180-185](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L180-L185)
- [AppContainer.kt:235-250](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L235-L250)
- [AppContainer.kt:372-385](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L372-L385)
- [AppContainer.kt:427-440](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L427-L440)
- [HardcoverDatabase.kt:272-281](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt#L272-L281)
- [TextFixData.kt:61-74](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L61-L74)

## Detailed Component Analysis

### Main database schema evolution
The main database is currently version 91 and declares four auto-migrations spanning the newest upgrades, while everything below version 88 remains explicit. Room will generate `AutoMigration_<From>_<To>_Impl` classes for each declared pair and bundle them into the `MIGRATIONS` constant used at runtime. The corresponding auto-generated implementation classes appear in the Gradle build cache under `build/generated/ksp` for every variant.

The hand-written `MIGRATIONS` array lists migrations from 1→2 through 87→88 explicitly. Because Room needs to walk from any installed version to the latest, a missing link breaks startup rather than silently failing.

```mermaid
flowchart TD
    Start(["Open LiseurDatabase"]) --> Current{"Installed schema version?"}
    Current -->|"No previous database"| BuildNew["Create fresh tables at version 91"]
    Current -->|"Version N"| CheckLink{"Is migration N→N+1 registered?"}
    CheckLink -->|"Yes"| Apply["Apply MIGRATION_N_N+1"]
    Apply --> Next{"Reached version 91?"}
    Next -->|"No"| CheckLink
    Next -->|"Yes"| Ready["Build DAO-accessible database"]
    CheckLink -->|"No"| Fail["Room throws IncompleteException at runtime"]
```

**Diagram sources**
- [LiseurDatabase.kt:16-71](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L16-L71)
- [LiseurDatabase.kt:2485-2590](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L2485-L2590)
- [AppContainer.kt:180-185](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L180-L185)

**Section sources**
- [LiseurDatabase.kt:16-71](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L16-L71)
- [LiseurDatabase.kt:2485-2590](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L2485-L2590)

### Auto-migration wiring
When `exportSchema = true` is present, Room computes expected schema changes between two consecutive versions. If those changes fall within Room’s supported subset—such as adding or removing columns while preserving names and types—the processor emits an automatic migration implementation alongside the exported JSON. When the change cannot be expressed automatically, Room cannot generate the bridge and will fail compilation unless a handwritten migration bridges the gap.

For the main database, auto-migrations are only enabled for the newest transitions, leaving older history under handwritten control. Other databases follow the same principle more broadly: `HardcoverDatabase` and `DriveSyncDatabase` rely on compact auto-migrations for recent steps, while `TextFixDatabase` and `TranslationCacheDatabase` spell out each transition manually.

| Database | Auto-migration declarations | Manual migration array |
|---|---|---|
| `LiseurDatabase` | 80→81, 88→89, 89→90, 90→91 | Migrations up through 87→88; Room runs later ones separately |
| `HardcoverDatabase` | 1→2, 2→3 | None required |
| `DriveSyncDatabase` | 7→8 | Previous steps provided as `MIGRATIONS` |
| `CompanionDatabase` | Not declared | Migrations 1→2 through 4→5 supplied explicitly |
| `TranslationCacheDatabase` | Not declared | Migrations 1→2 through 5→6 supplied explicitly |
| `TextFixDatabase` | Not declared | Migration 1→2 supplied explicitly |
| `QuoteDatabase` | Not declared | None supplied |
| `WebNovelDatabase` | Not declared | None supplied |

**Section sources**
- [LiseurDatabase.kt:68-71](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L68-L71)
- [HardcoverDatabase.kt:264-269](file://app/src/play/kotlin/com/chmouel/liseur/hardcover/HardcoverDatabase.kt#L264-L269)
- [DriveSyncDatabase.kt:33-36](file://app/src/play/kotlin/com/chmouel/liseur/drive/DriveSyncDatabase.kt#L33-L36)
- [CompanionStore.kt:325-332](file://app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L325-L332)
- [SavedTranslations.kt:473-476](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L473-L476)
- [TextFixData.kt:67-74](file://app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixData.kt#L67-L74)

### Export and variant scoping
The KSP configuration routes all schema exports to `app/schemas` through the project-relative `$projectDir/schemas` expression. After generation, the debug source set registers that directory as an additional asset root. Robolectric tests read exported schemas through Android’s asset manager, which under instrumentation resolves against the merged debug assets.

The comment in the build script states the policy clearly: release builds must not carry roughly one hundred kilobytes of database description JSON, because production users never open those files. Consequently, only the `debug` source set includes `app/schemas`, keeping the artifact size small and preventing accidental leakage of internal schema details into shipping artifacts.

**Section sources**
- [app/build.gradle.kts:307-320](file://app/build.gradle.kts#L307-L320)

### Known compatibility-testing gap
`MigrationTest` iterates every release version of the main database from 1 up to the final value, creates a clean database at that version, and then runs the complete `MIGRATIONS` chain to the latest version. This catches broken SQL and schema-name errors for old upgrades, but it does not assert that every user-facing field survived round-tripping for each individual version. Several related assertions cover specific fields—book details cascading, metadata checks, and pending-sync records—but the loop itself does not inspect row data per transition.

Other databases have narrower coverage:

| Test class | Validated range | Assertion style |
|---|---|---|
| `MigrationTest` (main database) | 1 → LATEST | Creates every intermediate schema and validates migration chain |
| `TranslationCacheMigrationTest` | 2 → 6 | Verifies translated sentences, mode defaults, sync stamps, and whole-book jobs |
| `DriveSyncMigrationTest` | 2 → 8 | Verifies accounts, outbox batches, conflict rows, record state, and version clocks |

The practical consequence is that compatibility regression risk shifts onto manual review. A contributor may change an entity without touching the migration assertion that guards a field consumed by an upstream feature. Nothing prevents compiling past a change if the new schema still satisfies Room’s structural expectations.

**Section sources**
- [MigrationTest.kt:1-45](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L1-L45)
- [MigrationTest.kt:2322-2330](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L2322-L2330)
- [TranslationCacheMigrationTest.kt:13-45](file://app/src/test/kotlin/com/chmouel/liseur/translate/TranslationCacheMigrationTest.kt#L13-L45)
- [TranslationCacheMigrationTest.kt:124-136](file://app/src/test/kotlin/com/chmouel/liseur/translate/TranslationCacheMigrationTest.kt#L124-L136)
- [DriveSyncMigrationTest.kt:15-45](file://app/src/testPlay/kotlin/com/chmouel/liseur/drive/DriveSyncMigrationTest.kt#L15-L45)
- [DriveSyncMigrationTest.kt:192-206](file://app/src/testPlay/kotlin/com/chmouel/liseur/drive/DriveSyncMigrationTest.kt#L192-L206)

### Dependency injection and repository consumption
The main database factory lives directly on `AppContainer` as a regular property built once through `Room.databaseBuilder`. Repositories consume it through DAO getters exposed by `LiseurDatabase`. Feature-scoped databases are typically wrapped inside another factory layer created by feature-specific containers, but the top-level container owns the durable instances that the rest of the application receives.

```mermaid
classDiagram
    class AppContainer {
        +database : LiseurDatabase
        -savedTranslationsOpening : Lazy
        -companionStoreOpening : Lazy
        -quoteDatabase : QuoteDatabase
        +clearBookTranslations(url) void
        +pageTranslations(url) PageTranslationCache
    }

    class LiseurDatabase {
        +bookDao() BookDao
        +readingProgressDao() ReadingProgressDao
        +annotationDao() AnnotationDao
        +wordSyncDao() VocabularyWordSyncDao
        +readAloudSessionDao() ReadAloudSessionDao
        +MIGRATIONS : Array~Migration~
    }

    class SavedTranslations {
        +forBook(url) PageTranslationCache
        +modeFor(url) Mode
        +clearBook(url, clears) void
    }

    class CompanionStore {
        +recaps() CompanionRecapDao
        +codex() CodexDao
    }

    class QuoteDatabase {
        +quotes() QuoteDao
    }

    AppContainer --> LiseurDatabase : "builds and owns"
    AppContainer --> SavedTranslations : "creates"
    AppContainer --> CompanionStore : "creates"
    AppContainer --> QuoteDatabase : "creates lazily"
    SavedTranslations --> LiseurDatabase : "reads present books"
```

**Diagram sources**
- [AppContainer.kt:180-185](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L180-L185)
- [AppContainer.kt:235-250](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L235-L250)
- [AppContainer.kt:372-385](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L372-L385)
- [AppContainer.kt:427-440](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L427-L440)
- [SavedTranslations.kt:478-510](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L478-L510)

The quote database is the clearest example of lazy dependency construction with an intentional downgrade policy. Its builder calls `fallbackToDestructiveMigration(dropAllTables = true)`, meaning that on schema mismatch the cached quotes drop and are reconstructed from recent reading activity. That trade-off is acceptable for ephemeral derived data but is dangerous to replicate on durable entities.

**Section sources**
- [AppContainer.kt:427-440](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L427-L440)

### Migration failure behavior
Room performs schema discovery and migration at database creation time. When it detects that the on-disk schema version exceeds the code declaration, or when a required migration link is absent, it throws a runtime exception before application code reaches normal business logic. The main benefit is early failure; the downside is that the failure surfaces at startup rather than inside a controlled error screen.

A mismatch therefore becomes a user-visible crash unless callers wrap initialization in defensive handling. For this reason, durable databases should prefer explicit migration chains or carefully validated auto-migrations over destructive fallbacks. Destructive fallback appears only in non-critical storage such as the quote cache.

**Section sources**
- [AppContainer.kt:427-440](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L427-L440)
- [LiseurDatabase.kt:2485-2590](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L2485-L2590)

## Dependency Analysis
The database schema system depends on four layers:

1. **Annotation layer** — `@Database`, entities, and DAO interfaces define the conceptual schema.
2. **KSP processing layer** — the Room compiler reads `@Database.version`, `exportSchema`, and `autoMigrations`, then writes matching JSON files and generated migration implementations.
3. **Gradle configuration layer** — the `ksp.arg("room.schemaLocation", ...)` block routes outputs; the debug source set folds those files into assets.
4. **Runtime layer** — `AppContainer` builds databases with their migration arrays, and repositories use DAOs.

```mermaid
graph LR
    Entities["@Database and @Entity declarations"]
    KSPCfg["KSP argument:<br/>room.schemaLocation"]
    Processor["Room KSP processor"]
    Generated["Generated AutoMigration_*_Impl files"]
    Schemas["app/schemas/*.json"]
    DebugAssets["Debug assets merge"]
    Runtime["AppContainer + Room runtime"]
    Repos["Repositories and features"]

    Entities --> Processor
    KSPCfg --> Processor
    Processor --> Generated
    Processor --> Schemas
    DebugAssets --> Runtime
    Generated --> Runtime
    Schemas --> DebugAssets
    Runtime --> Repos
```

**Diagram sources**
- [app/build.gradle.kts:307-320](file://app/build.gradle.kts#L307-L320)
- [LiseurDatabase.kt:16-71](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L16-L71)
- [AppContainer.kt:180-185](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L180-L185)

There is no circular dependency inside the schema subsystem: entities depend only on Room types and domain models, the build script depends on neither Kotlin class definitions nor runtime values, and the runtime layer consumes only the generated migration arrays and the public database class. The only meaningful coupling is between a database class and its associated migration constants, which belong to the same file.

**Section sources**
- [app/build.gradle.kts:307-320](file://app/build.gradle.kts#L307-L320)
- [LiseurDatabase.kt:2485-2590](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L2485-L2590)

## Performance Considerations
Two performance-related concerns matter most for schema management:

- **Migration chain length.** The main database holds hundreds of entries in its migration array. Each incremental upgrade walks this list until it reaches the installed version, which means older installations perform progressively more steps. However, this work executes once at first launch after an update and is dominated by a small number of heavy migrations rather than pure array iteration, so the observable impact is concentrated at upgrade time rather than during ordinary queries.
- **Export artifact size.** Keeping exported JSON only in the debug asset merge preserves test fidelity while avoiding unnecessary APK bloat. Since release packaging deliberately omits the debug asset source directory, developers do not pay the delivery cost for schema descriptions that would otherwise be thousands of lines across 91 snapshots.

A future optimization worth considering is splitting the longest historical chain into logical segments so that frequently skipped transitions incur less work, but such a change requires careful sequencing because the current numbered sequence is part of the public upgrade contract.

**Section sources**
- [app/build.gradle.kts:307-320](file://app/build.gradle.kts#L307-L320)
- [LiseurDatabase.kt:2485-2590](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L2485-L2590)

## Troubleshooting Guide
The following table maps common symptoms to likely causes and remedies rooted in the schema machinery.

| Symptom | Likely cause | Remedy |
|---|---|---|
| Compilation fails with unresolved migration reference | `MIGRATIONS` array omitted a newly added migration | Add the object to the array in the owning database’s `companion` block |
| Build succeeds but startup crashes on upgrade | Missing `AutoMigration` declaration or handwritten migration between the installed and target version | Declare the pair in `autoMigrations` or supply the corresponding `Migration` subclass |
| Exported JSON is missing or stale | KSP did not run, `exportSchema` was removed, or the database class is unreachable | Keep `exportSchema = true` and rebuild the module that contains `@Database` |
| Release artifact unexpectedly grows | Schemas were folded into a non-debug source set or resources were included elsewhere | Revert the variant registration to `debug` only |
| Old data disappears after update | A database uses `fallbackToDestructiveMigration` on durable data | Replace destructive fallback with an explicit compatible migration |
| Migration test passes locally but fails on CI with Robolectric | Assets were not merged for the active test variant | Verify that the debug asset source directory is registered for the variant running the test |
| Reading position or sync state lost after upgrade | Entity changed without updating migration assertions or adding required columns | Increment `version`, implement or widen migration scope, and add field preservation assertions |

**Section sources**
- [app/build.gradle.kts:307-320](file://app/build.gradle.kts#L307-L320)
- [AppContainer.kt:427-440](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L427-L440)
- [LiseurDatabase.kt:68-71](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L68-L71)
- [MigrationTest.kt:1-45](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L1-L45)

## Conclusion
Lisezr treats Room schema evolution as a deliberate contract: a numeric version, an exported JSON snapshot per version, either an auto-migration declaration or a hand-written `Migration`, and a runtime assembly of all migrations. The main database carries the heaviest burden with 91 versions and mostly handwritten history, whereas the companion, quote, drive, hardcover, text-fix, webnovel, and translation-cache databases remain small and tightly scoped.

The strongest protections in place are clear and mechanical: `exportSchema = true` produces auditable JSON; KSP generates auto-migrations where safe; `AppContainer` centralizes database construction; and tests exercise at least a broad forward chain for the main database plus targeted field preservation for translation cache and Drive sync.

The weakest point is the absence of a full compatibility test suite that asserts every user-facing column survives every intermediate upgrade. Because migration numbers must stay perfectly synchronized with entity changes, contributors should treat the `versionCode`/`versionName` bump, JSON diff inspection, DAO compilation check, and migration-chain verification as a single atomic commit rather than optional finishing touches.

## Contributor Checklist: Changing an Entity
Before committing a field, column, or index change, verify each step explicitly.

1. Identify the owning database class and confirm whether the entity belongs to the main library database, companion recaps, quotes, Drive sync, Hardcover, text-fix, webnovel, or translation cache.
2. Increment the `version` attribute on that `@Database` annotation.
3. Choose the narrowest upgrade mechanism:
   - Use `autoMigrations = [AutoMigration(from = N, to = N + 1)]` if Room can express the change automatically.
   - Otherwise add a typed `object : Migration(N, N + 1)` implementing `migrate(...)`.
4. Ensure the migration object appears in the database’s `MIGRATIONS` array where Room expects it.
5. Regenerate exports by doing a clean build so KSP writes `app/schemas/<fully-qualified-db-class>/<N+1>.json`.
6. Inspect the JSON diff to confirm that only intended columns were added, renamed, dropped, re-typed, or constrained.
7. Confirm that every DAO query referencing the changed field still compiles. A rename that leaves a query untouched will not fail at compile time even though it will break the database at runtime.
8. Run the relevant migration test:
   - Main database: `MigrationTest`.
   - Translation cache: `TranslationCacheMigrationTest`.
   - Drive sync: `DriveSyncMigrationTest`.
9. If the change affects persisted reading positions, highlights, notes, sync state, or vocabulary, add or extend a focused assertion reproducing the pre-upgrade row shape and checking survival post-migration.
10. Bump `versionCode` and `versionName` in `app/build.gradle.kts` when preparing a release-bearing fork artifact.
11. Verify that debug tests still pass, because they consume the freshly emitted schemas through the merged debug assets.
12. Do not add the schemas directory to release resource sources. The comment in `app/build.gradle.kts` exists specifically to keep about one hundred kilobytes of generated JSON out of shipped products.

**Section sources**
- [app/build.gradle.kts:66-74](file://app/build.gradle.kts#L66-L74)
- [app/build.gradle.kts:307-320](file://app/build.gradle.kts#L307-L320)
- [LiseurDatabase.kt:68-71](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L68-L71)
- [MigrationTest.kt:1-45](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L1-L45)
- [TranslationCacheMigrationTest.kt:13-45](file://app/src/test/kotlin/com/chmouel/liseur/translate/TranslationCacheMigrationTest.kt#L13-L45)
- [DriveSyncMigrationTest.kt:15-45](file://app/src/testPlay/kotlin/com/chmouel/liseur/drive/DriveSyncMigrationTest.kt#L15-L45)