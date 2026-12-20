## Approach

Liseur uses a **domain-sealed-failure / result-return** pattern rather than unchecked `Exception` chains, with per-domain exception hierarchies kept only for cross-layer boundaries (HTTP clients, TTS services, translation adapters). The codebase mixes two complementary styles:

1. **Sealed interfaces/exceptions as return values or failure payloads** — used inside layer boundaries so callers can exhaustively match on outcome.
2. **Narrow domain `Exception` subclasses thrown across subsystems** — used where an exception type lets a caller distinguish recovery strategies (e.g. retry vs. prompt).

There is no global error/middleware framework (no Sentry integration, no shared exception dispatcher) — error presentation lives in the UI layer that consumes the sealed types.

## Key Files

- `app/src/main/kotlin/com/chmouel/liseur/translate/TranslationError.kt` — central translation failure taxonomy; a sealed `Exception` hierarchy (`InvalidKey`, `RateLimited`, `Network`, `Service`, `ModelNotFound`, `NoEndpoint`, `Refused`, `Empty`, `Truncated`, `Malformed`/`Protocol`, `NotSetUp`, `Changed`, `SettingsChanged`, `NotDownloaded`, `Unsupported`, `DeviceFailed`, `Failed`) with a `retryAfterMillis` field and `serverMessage(body)` JSON parser bounded at `MAX_SERVER_MESSAGE = 4_000`.
- `app/src/main/kotlin/com/chmouel/liseur/data/remote/SyncFailure.kt` — sealed interface `SyncFailure` (`Offline`, `Timeout`, `Unauthorised`, `Forbidden`, `NotFound`, `ServerError(code)`, `Malformed`, `InsecureTransport`, `StaleIdentity`, `PositionUnresolved`, `StatusUnresolved`, `LocalNetworkBlocked`) plus `RemoteResult<T>` (`Ok` / `Failed(answered, reason)`), `worthRetrying` and `label` properties, and `RemoteHttpFailure : IOException` marked `AnsweredFailure`.
- `app/src/main/kotlin/com/chmouel/liseur/companion/Investigation.kt` — `CompanionError` sealed class (`Malformed(code)`) for companion chat replies.
- `app/src/main/kotlin/com/chmouel/liseur/myimport/ImportModels.kt` — `ImportState.Failed(error, detail)` payload carrying an `ImportError`; `ImportException(error, detail, cause)` wraps it with chaining.
- `app/src/play/kotlin/com/chmouel/liseur/translate/MlKitTranslationService.kt`, `GeminiTtsClient.kt`, `DriveRestClient.kt` — throw domain exceptions (`TranslationError.X`, `SpeechError.X`, `DriveRestException`) from HTTP/TTS layers into the sealed-contract above.
- `app/src/testPlay/kotlin/com/chmouel/liseur/*Test.kt` — tests assert specific failure branches by throwing corresponding domain exceptions from fakes.

## Architecture & Conventions

### Per-domain failure models (sealed interface)

The dominant idiom is a small `sealed interface` describing *all* outcomes of an operation, e.g. `SyncFailure` and `HardcoverPushOutcome` in `HardcoverRepository.kt`. These types carry no PII — the KDoc for `SyncFailure` states explicitly: "Every value here is safe to show and safe to write to the log. None of them carries a URL". Each variant also exposes stable metadata used uniformly downstream: `worthRetrying`, `label`, or a `code` (as in `ServerError(code)`).

### `RemoteResult` as a value-returning alternative to throwing

For network calls, the project defines `RemoteResult<T>` with `Ok`/`Failed(answered, reason)` and accessors `valueOrNull()`, `failure`, `unreachable`. `unreachable` only resolves when `answered == false`, letting the caller (a shelf-walker in sync code) short-circuit a paged walk against a silent server without waiting each subsequent connect timeout.

### Sealed `Exception` sub-hierarchies for cross-layer errors

When an operation must leave a scope via throwing, Lirez groups failures under a sealed `Exception` base:

- `TranslationError(message, cause)` extends `java.lang.Exception` and provides `serverMessage`, `retryAfterMillis`, and a companion helper `retryAfter(header, now)` parsing both integer seconds and RFC-1123 date headers.
- `companion.Investigation.kt` declares `CompanionError` similarly.
- `ImportException` extends `java.io.IOException` and wraps an `ImportError` plus optional `detail` and `cause`.

These hierarchies exist precisely so a caller can `catch(TranslationError.RateLimited) { ... }` etc. They are not meant to be extended generically — each new case is a nested class under the parent.

### Distinguishing "answered" vs. "never answered"

Two mechanisms reinforce this distinction:

1. `SyncFailure` has a plain `sealed interface`; its transport wrapper `RemoteHttpFailure : IOException` is tagged with `AnsweredFailure`, documented as never escaping `[remoteCall]`.
2. `RemoteResult.Failed` stores `answered: Boolean = true` and exposes `unreachable` separately. This is consumed by sync coordination code that needs to know whether the server actually replied.

### Security-sensitive fields omitted from messages

`TranslationError`'s KDoc says "Messages never carry the key, the passage or its translation." Server-provided text goes through `TranslationError.serverMessage(body)`, which extracts `error.message`, `message`, or `detail` from JSON and truncates to 4 KB. Rate-limit responses additionally capture `Retry-After` in `retryAfterMillis`. `SyncFailure`'s KDoc documents the parallel rule: URLs and tokens are excluded because they may contain credentials.

### Retry policy expressed in domain data, not infrastructure

`SyncFailure.worthRetrying` computes whether re-attempting stands a chance directly from the variant, based on semantics (5xx and transient failures `true`; auth/forbidden/missing/local-network-blocked `false`). `TranslationError.RateLimited`/`retryAfterMillis` encode backoff intent as state on the failure itself.

### Exceptions used as control-flow flags inside one module

A few local helpers use private `Exception` subclasses purely for early-exit control flow within a single routine (e.g. `StorySummaries.kt: Fenced : Exception`, `WiktionaryClient.kt: ExpansionLimitReached : IOException`, `DriveChangeEngine.kt: InactiveDriveAccount : Exception`, `DriveEpubTransferManager.kt: UploadDeselectedException : Exception`). These are intentionally non-public.

### Presentation is handled at the UI boundary

There is no centralized middleware converting errors to user-facing text. Instead, composables and ViewModels inspect the sealed failure and choose an explanation. Because every `SyncFailure`/`TranslationError` is a small named enum-like shape, exhaustive `when` blocks can map to localized strings deterministically.

## Conventions Observed

- Failures of a single operation are modelled as a `sealed interface` or a `sealed class` extending `Exception`, not thrown as raw Kotlin exceptions (`throw RuntimeException(...)`).
- Every failure type's message is reviewed for secrets: the `SyncFailure` and `TranslationError` KDocs explicitly forbid embedding URLs, API keys, passages, or translations in `message`.
- Cross-layer boundaries prefer a typed result object (`RemoteResult`, `ImportState.Failed`) over throwing; exceptions are reserved for cases needing a catchable subtype for recovery strategy selection.
- Transient-vs-permanent failure classification is carried on the failure type (`worthRetrying`, `retryAfterMillis`) rather than computed ad hoc.
- Server-provided diagnostics are funneled through `TranslationError.serverMessage(body)` (bounded to 4 KB) before being logged or surfaced.
- Internal-only control-flow errors stay private `Exception` subclasses in the defining file and do not leak beyond their scope.
- Tests construct fake implementations that throw representative domain exceptions to exercise all branches of downstream consumers.