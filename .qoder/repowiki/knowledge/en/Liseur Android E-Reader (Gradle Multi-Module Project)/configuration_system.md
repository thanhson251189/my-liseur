## Approach

Liseur has no centralized `application.properties`, `.yaml`, or env-file config loader. Runtime configuration is split across three independent mechanisms:

1. **User preference persistence** — `androidx.datastore.preferences.DataStore` files (`reader_preferences`, `settings_sync`) accessed through typed repository classes.
2. **Structured settings & server state** — Room SQLite databases (`LiseurDatabase` in `app/schemas/...`) plus a few ad-hoc JSON-on-disk artifacts for settings snapshots and sync tracking.
3. **Build-time / flavor-time constants** — Gradle `build.gradle.kts` `buildConfigField(...)` declarations consumed via Android `BuildConfig` (version token, reporting token, fork flags).

The application wiring entry point is `AppContainer.kt`, constructed once by `LiseurApplication.onCreate()` and exposed as a singleton-like field on the `Application` subclass. It builds the Room database, HTTP client, repositories, and feature factories; there is no separate DI framework (no Hilt/Dagger/Koin modules).

## Key Files and Packages

| Area | File / Package | Role |
|------|----------------|------|
| Composition root | `app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt` | Manual factory of all app-wide services; owns `database` (Room), `httpClient`, `networkAvailability`, feature factories, reading tracker, library sync coordinator. Exposed as `container` on the `Application`. |
| Application bootstrap | `app/src/main/kotlin/com/chmouel/liseur/LiseurApplication.kt` | Initializes crash handler, locale, image loader, then `AppContainer`; starts background syncs and foreground lifecycle observers. |
| Reading preferences | `app/src/main/kotlin/com/chmouel/liseur/data/settings/ReaderPreferencesRepository.kt` | Typed `DataStore` key-value access for font, theme, brightness, margins, typography. Defines `READER_BACKUP_TYPES` map and `Keys` object of keys used to build/restore backup JSON. |
| Settings sync tracking | `app/src/main/kotlin/com/chmouel/liseur/data/settings/SettingsSyncRepository.kt` | Stores per-account last-seen values + pending-key sets under a single `settings_sync` datastore; implements the "settings stay on device" ADR-0041 protocol. |
| Application settings model | `app/src/main/kotlin/com/chmouel/liseur/data/settings/AppSettings.kt` | Holds app-level settings data classes (`AppSettings`, `CardStamp`, etc.) and `AppSettingsRepository` at line ~598; centralizes settings serialization and backup types. |
| Backup helpers | `app/src/main/kotlin/com/chmouel/liseur/data/settings/BackupPreferences.kt` | Generic `backupJson` / `applyBackupJson` / `validateBackupJson` logic that turns typed DataStore maps into/from `JSONObject` payloads. |
| Voice preferences | `app/src/main/kotlin/com/chmouel/liseur/data/settings/VoicePreferences.kt` | TTS voice choice persisted alongside reading prefs. |
| App-level constants | `app/build.gradle.kts` | `flavorDimensions += "distribution"`, flavors `dev` / `foss` / `play`, `buildConfigField("String", "REPORTING_PROJECT_TOKEN", ...)` per flavor, `buildConfigField("int", "FORK_BUILD", ...)`, `applicationId` overrides per flavor. |
| DB schemas | `app/schemas/` | Directory per `@Database` class, one JSON per version number (e.g. `com.chmouel.liseur.data.db.LiseurDatabase/91.json`). |
| BuildConfig consumers | `translate/OpenAiChatClient.kt`, `myupdate/MyUpdateController.kt`, `ui/settings/AboutScreen.kt`, `reader/LibraryViewModel.kt` | Read `BuildConfig.VERSION_NAME`, `DEBUG`, `FORK_BUILD`, `REPORTING_PROJECT_TOKEN`. |

## Architecture and Conventions

### No shared configuration registry
There is no central `Config`/`Settings` object holding every setting string. Instead each subsystem owns its own preference store name:

- Reader settings → `reader_preferences` datastore (`preferencesDataStore(name = "reader_preferences")`).
- Settings-sync metadata → `settings_sync` datastore (`preferencesDataStore(name = "settings_sync")`).
- Additional stores appear for reading pace, session state, etc. under the same `data.settings` package.

### DataStore + typed keys
All user-facing preferences are backed by `androidx.datastore.preferences.core.Preferences` with explicitly declared `stringPreferencesKey` / `booleanPreferencesKey` / `intPreferencesKey` / `doublePreferencesKey` / `floatPreferencesKey` / `stringSetPreferencesKey` identifiers. A common pattern is an internal `object Keys` inside each repository that groups those keys, plus a top-level map such as `READER_BACKUP_TYPES` in `ReaderPreferencesRepository` that associates human-readable names with `BackupValueType` enum values for export/import.

### Backup format is schema-versioned JSON
The `BackupPreferences` helpers treat preference sets as a `Map<String, Any>` and serialize to `org.json.JSONObject`. Backup validation/round-tripping goes through the `*BACKUP_TYPES` maps so malformed input cannot silently corrupt the datastore. This makes backups the de-facto portable schema for settings between versions.

### Room for structured settings
`LiseurDatabase` (with migrations listed under `app/schemas/...`) stores the canonical server/account/session/reading-position data and the `SettingsSnapshot` rows referenced by `SettingsSyncRepository`. The migration table is auto-generated by Room; every new schema version needs a file under `app/schemas/<db-class>/N.json`.

### BuildConfig + Gradle for compile-time configuration
`app/build.gradle.kts` injects constants via `buildConfigField`: `FORK_BUILD`, `REPORTING_PROJECT_TOKEN`, plus `VERSION_NAME` from gradle properties. Flavors `dev`, `foss`, `play` supply different manifest overlays, resource directories, and Kotlin source sets under `src/dev`, `src/foss`, `src/play`; the Play flavor additionally ships `posthog.txt` license assets. Fork-specific overrides include `applicationId = "com.chmouel.liseur.fork"` and `applicationIdSuffix = ".dev"` for debug, documented as a comment in `MY_CHANGES.md`.

### Feature toggling via source-set flavors
Flavor source sets act as the feature-gate mechanism: `foss` and `play` provide substitute Kotlin packages (e.g. `com.chmouel.liseur.providers`, `insights`, `drive`, `hardcover`) that shadow or extend the `main` implementations. There is no runtime feature-flag service beyond what the UI reads from preferences.

### Service accounts and endpoints are user-configurable
Server URLs, API keys, and account credentials for external servers (Calibre, Komga, BookOrbit, Kosync) live in the `LiseurDatabase` tables and are read back by network clients. API tokens for OpenAI-compatible translators are stored per-server rather than in `gradle.properties`, so they can differ per user.

## Conventions and Constraints

- User-preference data is always persisted through an `androidx.datastore.preferences` `DataStore<Preferences>` named explicitly at declaration site; there are no bare `SharedPreferences` calls. The convention is one datastore name per logical setting group.
- Every mutable preference must have a corresponding typed key in the owning `object Keys` (or equivalent) so it can be listed in a `*BACKUP_TYPES` map. Backup round-trip requires this mapping, which acts as the enforcement boundary between readable and unreadable stores.
- Backup payloads are validated against `*BACKUP_TYPES` before applying them (`values.validateBackupJson(READER_BACKUP_TYPES)`); a malformed payload aborts the whole edit rather than partially corrupting the store. This is enforced at call sites, not by the type system.
- Settings-sync metadata uses a string-prefix key scheme (`v:$accountKey:` prefix + `d:$accountKey` device marker + `p:$accountKey` pending set) over a single datastore. Adding a new tracked setting only means adding a prefixed key entry; changing the account key invalidates peers automatically. Documented behavior is defined in ADR-0041.
- Each room `@Database` requires a matching JSON snapshot under `app/schemas/<class-name>/<version>.json` for Room's schema verification. New entity changes require both a new `MIGRATIONS` array entry and a new JSON snapshot file.
- Build-time-only values go in `app/build.gradle.kts` `buildConfigField(...)` rather than in a plaintext config file; `Debug` / `Fork` / `ReportingProjectToken` fields are consumed exclusively via `com.chmouel.liseur.BuildConfig`.
- Flavor dimension `distribution` drives `dev`/`foss`/`play` compilation unit substitution; changing feature availability means adding/removing packages under the corresponding `src/<flavor>/kotlin` tree.
- Secrets (server URLs, API tokens) are never committed in a global config file. Per-user tokens enter through the UI and land in Room; PostHog and update-channel tokens are injected from Gradle build variables.

## Applicable Scope

This applies to the Liseur Android multi-module project as described. There is no separate desktop/server-side configuration system in scope.