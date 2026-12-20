## What system/approach is used

Liseur does **not** use a structured-logging framework (no Timber, no SLF4J, no kotlinx-logging) and has **no application-wide log-level or log-sink configuration**. All production logging goes through the platform API `android.util.Log`, imported from `android.content.Context`'s package.

## Key files

The pattern is consistent across the codebase; there is no central logger module. Representative usages appear in:

- `app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt` — imports `android.util.Log`
- `app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteCatalogRepository.kt` — uses `Log.e` / `Log.i` with a class-level `TAG`
- `app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt` — uses `Log.w` with a literal tag name
- `app/src/main/kotlin/com/chmouel/liseur/myupdate/MyUpdateController.kt`
- `app/src/main/kotlin/com/chmouel/liseur/tts/UtterancePrefetcher.kt`
- `app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt`, `ReaderScreen.kt`
- Numerous classes under `data/liseursync`, `data/calibre`, `data/komga`, `data/opds`, `translate`, `mypretranslate` — all import `android.util.Log`

## Architecture and conventions

### Per-class TAG constant
The dominant convention is to declare a string constant named `TAG` holding a stable, human-readable identifier for the log source. It is typically declared as:
- `private const val TAG = "…"` inside a companion object (`companion object { private const val TAG = … }`) when the class is large, or
- `const val TAG = "…"` at top level of a class/inside an inner companion.

Examples observed: `RemoteCatalogRepository.TAG = "RemoteCatalog"`, `MoxhiDownloadService.TAG = "MoxhiDownloadService"`, `LiseurSyncPositionSync.TAG = "liseur-sync-positions"`, `UserFontRepository.TAG = "UserFonts"`, `KomgaHttp.TAG = "komga-http"`, `PreTranslate.TAG`, `book-upload`, `home-quote`, `LiseurWidgetReceiver`.

### Log levels used
Only a subset of the `Log.*` methods is used in practice. The observed invocations are:
- `Log.d(TAG, ...)` / `Log.v(...)` — debug/tracing messages
- `Log.i(TAG, ...)` / `Log.i(TAG, msg, throwable)` — informational, including error context
- `Log.w(TAG, ...)` / `Log.w(TAG, msg, throwable)` — warnings, including thrown exceptions
- `Log.e(TAG, ...)` / `Log.e(TAG, msg, throwable)` — errors, including thrown exceptions

Calls follow two shapes — plain `(tag, message)` and `(tag, message, Throwable)` — so stack traces are captured where needed.

### Literal tags as fallback
Where no `TAG` constant is available, callers fall back to a hard-coded string literal passed directly to `Log.*`, e.g. `Log.w("MoxhiModelStore", …)` in `MoxhiModelStore.kt`. This is inconsistent with the TAG-constant rule but is a real, observable pattern.

### No structured fields
Log output is **unstructured**: messages are raw Kotlin string concatenations like `"Downloading ${set.repo} failed: ${e.message}"` or "The catalog refresh failed unexpectedly". There are no JSON keys, no event names, no correlation IDs, and no shared record type that gets serialized.

### No initialization / sink wiring
There is no `Timber.init`, no custom `LogWriter`, no file sink, and no `adb` tag filter harness. `logcat` output is entirely determined by Android's default behavior.

## Conventions and constraints

- **Convention (descriptive)**: add `import android.util.Log` at the top of any file that logs and define a `TAG` constant describing the logical subsystem; use `Log.d/i/w/e` with `(TAG, message)` or `(TAG, message, exception)`.
- **Constraint documented by enforcement**: there is no build-time, lint, or static-analysis rule discovered in this repository that enforces a specific log format or forbids another logging library. Gradle `build.gradle.kts` files, `pre-commit-config.yaml`, and `gradle.properties` do not reference a logging linter.
- **Constraint observed**: `androidx.logging` / `android/util/logging` is **not imported anywhere**; usage is exclusively `android.util.Log`.
- **Observed scope**: logging is present mainly in long-lived services and data layers (catalog sync, drive sync, calibre/komga/opds clients, Liseur Sync, translation/TTS, Moxhi models, pre-translate, widget update). UI-heavy composables rarely log directly.