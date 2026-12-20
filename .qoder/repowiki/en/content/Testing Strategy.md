# Testing Strategy

<cite>
**Referenced Files in This Document**
- [build.gradle.kts](file://build.gradle.kts)
- [app/build.gradle.kts](file://app/build.gradle.kts)
- [gradle/libs.versions.toml](file://gradle/libs.versions.toml)
- [tests/README.md](file://tests/README.md)
- [tests/lib/device.sh](file://tests/lib/device.sh)
- [tests/bookorbit/ParserSmoke.java](file://tests/bookorbit/ParserSmoke.java)
- [tests/bookorbit/capture.html](file://tests/bookorbit/capture.html)
- [app/src/test/kotlin/com/chmouel/liseur/reader/PageSwapsForkTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/reader/PageSwapsForkTest.kt)
- [app/src/main/kotlin/com/chmouel/liseur/translate/PageSwaps.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageSwaps.kt)
- [app/src/testFoss/kotlin/com/chmouel/liseur/insights/FossReportingTest.kt](file://app/src/testFoss/kotlin/com/chmouel/liseur/insights/FossReportingTest.kt)
- [app/src/testFoss/kotlin/com/chmouel/liseur/insights/LocalCrashReportTest.kt](file://app/src/testFoss/kotlin/com/chmouel/liseur/insights/LocalCrashReportTest.kt)
- [app/src/testPlay/kotlin/com/chmouel/liseur/insights/ReportingTest.kt](file://app/src/testPlay/kotlin/com/chmouel/liseur/insights/ReportingTest.kt)
- [app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt)
- [docs/fork/bilingual-colors.md](file://docs/fork/bilingual-colors.md)
- [Makefile](file://Makefile)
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
This document describes the testing strategy for the application, covering the three test source sets (`test`, `testFoss`, `testPlay`), the rationale for separating Play-only and foss-only assertions, unit testing practices (coroutines-test, Robolectric, Room in-memory schemas, Rhino DOM isolation), instrumented/testing support libraries, and the non-build verification utilities under `tests/`. It also explains how schema migration correctness is verified today and where gaps remain between the 91 published schemas and test coverage. Finally, it provides a practical checklist for writing a new test and guidance on CI failures and flaky coroutines behavior.

The current codebase adds one fork-specific unit test class — `PageSwapsForkTest` — which drives the styled-span machinery (`PageSwaps.sync`, `shownWords`, `setColors`) over an in-process JavaScript DOM instead of a real browser or Android layout tree. That test stays in `app/src/test` so it runs inside every Gradle suite without affecting upstream `PageSwapsTest`, but it depends on the `org.mozilla:rhino` dependency declared explicitly for the test source set. See the Fork Styled-Span Tests section for its design.

## Project Structure
The project uses an Android Gradle setup with one application module (`app`) plus shared resources. The key layout for testing is:

```mermaid
graph TB
    subgraph "Build"
        BuildGradle["build.gradle.kts"]
        AppGradle["app/build.gradle.kts"]
        Versions["gradle/libs.versions.toml"]
        Makefile["Makefile"]
    end

    subgraph "Sources"
        MainSrc["app/src/main - production code + schemas/"]
        TestSrc["app/src/test - shared unit tests<br/>+ PageSwapsForkTest (Rhino DOM)"]
        TestFoss["app/src/testFoss - FOSS-only unit tests"]
        TestPlay["app/src/testPlay - Play-only unit tests"]
    end

    subgraph "Non-Build Verification"
        TestsReadme["tests/README.md"]
        DeviceLib["tests/lib/device.sh"]
        ParserSmoke["tests/bookorbit/ParserSmoke.java"]
        CaptureFixture["tests/bookorbit/capture.html"]
    end

    BuildGradle --> AppGradle
    AppGradle --> TestSrc
    AppGradle --> TestFoss
    AppGradle --> TestPlay
    AppGradle --> MainSrc
    TestsReadme --> DeviceLib
    Makefile --> AppGradle
    CaptureFixture --> ParserSmoke
```

**Diagram sources**
- [app/build.gradle.kts:216-262](file://app/build.gradle.kts#L216-L262)
- [tests/README.md:1-126](file://tests/README.md#L1-L126)
- [Makefile:115-144](file://Makefile#L115-L144)

Key observations from the build:
- The root build file applies AGP 9, Kotlin Compose, and KSP only as plugin aliases; the app module owns its dependencies and source set wiring.
- `app/build.gradle.kts` defines two product flavors (`foss`, `play`), where `play` is the default flavor and ships extra configuration such as reporting telemetry.
- Unit test options are configured with `isIncludeAndroidResources = true`, `isReturnDefaultValues = true`, and parallel execution via `maxParallelForks`, because each suite creates its own MockWebServer and in-memory Room database.
- The exported schema directory (`app/schemas`) is added to the merged assets of the `debug` source set so Robolectric can read the JSON files at runtime.
- `ksp` emits schemas into `app/schemas` through `room.schemaLocation`.
- `testImplementation(libs.rhino)` pulls `org.mozilla:rhino:1.9.2` so `PageSwapsForkTest` can evaluate the embedded JS DOM and call back into Kotlin through the normal package imports.

**Section sources**
- [build.gradle.kts:1-8](file://build.gradle.kts#L1-L8)
- [app/build.gradle.kts:216-295](file://app/build.gradle.kts#L216-L295)
- [app/build.gradle.kts:341](file://app/build.gradle.kts#L341)
- [gradle/libs.versions.toml:32-33](file://gradle/libs.versions.toml#L32-L33)
- [gradle/libs.versions.toml:75-97](file://gradle/libs.versions.toml#L75-L97)

## Core Components
Testing rests on four pillars:

- **Shared JVM unit tests** under `app/src/test`: logic around EPUB parsing, DB accessors, sync clients, library metadata, vocabulary, reading stats, and — through an in-process Rhino engine — the fork's PageSwaps styled-span pipeline. These run fast in CI using Robolectric and in-memory databases.
- **FOSS-only tests** under `app/src/testFoss`: assertions that the F-Droid/GitHub distribution must satisfy — for example, that previous opt-in cannot enable reporting and that local crash reports sanitize secrets.
- **Play-only tests** under `app/src/testPlay`: assertions about features present only on the Play distribution — Google Drive sync, Hardcover, Gemini translation/TTS, and Play-specific reporting behavior.
- **Non-build device scenarios** under `tests/`: shell-driven e2e smoke tests against a real device or emulator over ADB, covering offline opening, timing budgets, and connectivity.

The separation exists because flavor-specific implementations differ at compile time. A `foss` build never includes ML Kit or Google Play Services auth, so Play-only code is not visible there. Conversely, FOSS tests assert behavioral constraints that only make sense without Play integrations. Running them together would force either conditional compilation or flaky guards, so the build wires two independent suites.

**Section sources**
- [app/build.gradle.kts:216-295](file://app/build.gradle.kts#L216-L295)
- [app/build.gradle.kts:353-359](file://app/build.gradle.kts#L353-L359)
- [tests/README.md:1-25](file://tests/README.md#L1-L25)

## Architecture Overview
The following diagram maps how the test suites are wired through Gradle, which test libraries they use, and what boundaries they exercise — including the Rhino-backed fork test path.

```mermaid
graph TB
    Gradle["Gradle tasks: test / testFast / check"]
    FossSuite["FossDebugUnitTest"]
    PlaySuite["PlayDebugUnitTest"]
    TestLibs["JUnit / coroutines-test / mockwebserver<br/>Robolectric / room-testing / androidx.test.core / rhino"]
    RoomDB["In-memory Room (LiseurDatabase)"]
    MockWeb["MockWebServer (OKHttp)"]
    RhinoEngine["Mozilla Rhino Context + Scriptable"]
    JS_DOM["Embedded JS DOM:<br/>El, Txt, range, walker, location"]
    AppMain["Production sources (main)"]
    DevScenarios["tests/*.sh scenarios"]

    Gradle --> FossSuite
    Gradle --> PlaySuite
    FossSuite --> AppMain
    PlaySuite --> AppMain
    TestLibs --> RoomDB
    TestLibs --> MockWeb
    RhinoEngine --> JS_DOM
    RhinoEngine --> AppMain
    DevScenarios -->|"ADB + sqlite3"| AppMain
```

**Diagram sources**
- [Makefile:115-144](file://Makefile#L115-L144)
- [app/build.gradle.kts:216-295](file://app/build.gradle.kts#L216-L295)
- [app/src/test/kotlin/com/chmouel/liseur/reader/PageSwapsForkTest.kt:30-70](file://app/src/test/kotlin/com/chmouel/liseur/reader/PageSwapsForkTest.kt#L30-L70)
- [gradle/libs.versions.toml:75-97](file://gradle/libs.versions.toml#L75-L97)

## Detailed Component Analysis

### Test Source Sets: `test`, `testFoss`, `testPlay`
The `test` source set contains general-purpose, flavor-independent unit tests. Examples cover companion lookups, BookOrbit parsing, calibre/Komga clients, library import/export, vocabulary, statistics, and the PageSwaps fork tests described below.

`testFoss` is compiled into the FOSS variant only. It asserts properties required by the FOSS distribution. For instance, `FossReportingTest` verifies that a previously written opt-in flag cannot be turned on when the current build does not include reporting, and confirms the corresponding settings entry is absent. `LocalCrashReportTest` runs on Robolectric and validates that crash drafts contain sanitized traces and do not leak secrets, and that only the latest crash persists after repeated dispatches.

`testPlay` is compiled into the Play variant only. Its tests depend on Play-only classes such as Drive, Hardcover, Gemini, and PostHog integration. `ReportingTest` drives a `PostHogUsageReporting` instance against a real `MockWebServer` to verify queuing, buffering, provider settings propagation, overflow handling, and that buffered events disappear on opt-out. It also sets `@Config(sdk = [35], application = Application::class)` and runs under `RobolectricTestRunner`, because it needs an `Application` context through `ApplicationProvider`.

**Section sources**
- [app/src/testFoss/kotlin/com/chmouel/liseur/insights/FossReportingTest.kt:1-29](file://app/src/testFoss/kotlin/com/chmouel/liseur/insights/FossReportingTest.kt#L1-L29)
- [app/src/testFoss/kotlin/com/chmouel/liseur/insights/LocalCrashReportTest.kt:1-61](file://app/src/testFoss/kotlin/com/chmouel/liseur/insights/LocalCrashReportTest.kt#L1-L61)
- [app/src/testPlay/kotlin/com/chmouel/liseur/insights/ReportingTest.kt:1-200](file://app/src/testPlay/kotlin/com/chmouel/liseur/insights/ReportingTest.kt#L1-L200)
- [app/build.gradle.kts:353-359](file://app/build.gradle.kts#L353-L359)

### Fork Styled-Span Tests: `PageSwapsForkTest`
`PageSwapsForkTest` exercises the styled-span machinery implemented in `com.chmouel.liseur.translate.PageSwaps` — the same class used to inject bilingual color, dialogue italics, and wrapped-sentence reads — but against an in-process JavaScript DOM rather than a real browser or Android view tree. Keeping the test class next to `PageSwaps` but separate from the upstream `PageSwapsTest` means upstream merges stay clean while the fork gains a deterministic regression surface.

**What the test verifies:**

| Verified behavior | Entry points exercised | Relevant assertion shape |
|---|---|---|
| Bilingual swaps give the original line and the translation line their own color spans | `PageSwaps.sync(url, run, index, swaps)` and `PageSwaps.setColors(original, translation)` | Two colored `span` nodes plus unchanged text nodes survive; matching `color: <hex> !important;` style attributes are attached |
| Dialogue italics italicize only the quoted tail of the translated sentence | `sync(...)` with `italic = true` | One italic span wrapping the quotation, surrounding words remain plain |
| A sentence following a bilingual wrap is located exactly once and its shown-text prefix includes the swapped text | `PageSwaps.shownWords(url, sentence)` | Returned JSON holds `text` equal to the searched word and a `before` field composed of the inserted translated segment |
| Clearing colors restores the single text node and keeps lookup findable | `setColors(null, null)` | Pieces collapse back to unspliced text; `shownWords` still matches |
| Weak-italic reading fonts fall back to Inter for dialogue rendering | `sync(...)` with `fontFamily = "Literata, serif"` | Resulting element style carries `font-family: Inter` |

**How the fake DOM works.** Each test constructs a `com.mozilla.javascript.Context` pinned to `VERSION_ES6`, installs the bundled `DOM` snippet into the scope, and evaluates a thin harness script that creates a `<p class="a">` body, assigns `document.location.href`, calls `block()` to register a queryable selector, and then evaluates the Kotlin-generated script returned by `PageSwaps.sync(...)` or `PageSwaps.setColors(...)`. Because Rhino exposes standard ES6 modules and a minimal globals object, the PageSwaps code path can run the same CSS/style/element mutation logic it targets in a real page.

`DOM` supplies a small element registry, an `El` constructor with `nodeType`, `children`, `style`, `attrs`, `setAttribute/getAttribute/removeAttribute`, `appendChild/insertBefore/removeChild`, `contains/closest/querySelector`, plus `createTextNode/createElement`, `createRange`, `createTreeWalker`, `getComputedStyle`, `location`, `window.innerWidth/Height`, and `NodeFilter.SHOW_TEXT`. Text positions are tracked through a flattening walk (`flatPage` → `absPos`) so `Range.toString`-style substring lookups behave like a browser, and a tiny `block(sel, data)` helper anchors selectors into `registry[sel]` so `pieces(selector)` and `styleAttrs(selector)` can inspect mutations.

Every evaluated script goes through `pageScript(script)`, which rewrites all bare `const` occurrences to `var`. This is necessary because Rhino treats `const` as function-scoped, so a reused variable name destructured in one loop clashes with the same name in another; replacing them avoids cross-call contamination inside a single `Context`.

**Failure reporting.** `eval(script)` catches `RhinoException` and rethrows an `AssertionError` whose message embeds the Rhino message plus the offending source line resolved through `lineSource()` and `lineNumber()`, making DOM/script errors readable in JUnit output rather than opaque.

**Public API boundaries observed by the tests:**

- `PageSwaps.sync(url, run, index, swaps)`: applied during initial page read to insert wrapped sentences and return a script string the DOM executes; `run == 1` marks a post-read sync where swap state is already present.
- `PageSwaps.shownWords(url, sentence)`: converts a `PageSentence` into a search script that resolves the matched offset and returns JSON carrying `text` and `before`; `selector` defaults to `"p.a"`.
- `PageSwaps.setColors(original, translation)`: resets color spans to a single text node or remaps two colors; passing `null` clears previously injected attributes.

The shared DOM snippet lives in the `private companion object` at the bottom of the test class and is referenced by both construction and inspection helpers, so adding a new element feature requires editing exactly one place.

**Diagram sources**
- [app/src/test/kotlin/com/chmouel/liseur/reader/PageSwapsForkTest.kt:1-347](file://app/src/test/kotlin/com/chmouel/liseur/reader/PageSwapsForkTest.kt#L1-L347)
- [app/src/main/kotlin/com/chmouel/liseur/translate/PageSwaps.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageSwaps.kt)

```mermaid
sequenceDiagram
    participant Test as "PageSwapsForkTest"
    participant Context as "Rhino Context + Scriptable"
    participant PageSwap as "com.chmouel.liseur.translate.PageSwaps"
    participant DOM as "JS DOM (El/Txt/Range)"
    participant Assertion as "junit.Assert"

    Test->>Context: enter() + initStandardObjects()
    Test->>Context: eval(DOM)
    Test->>Context: eval(harness: body, location.href, block("p.a", ...))
    Test->>PageSwap: sync(url, run, 0, swaps.toList())
    PageSwap-->>Test: generated script string
    Test->>Context: eval(generated script, rewriting const→var)
    Context->>DOM: createElement/textNode/setAttribute
    Test->>PageSwap: setColors(original, translation)
    PageSwap-->>Test: script setting data-color + style
    Test->>DOM: pieces() + styleAttrs()
    DOM-->>Test: inspected element tree
    Test->>Assertion: assertEquals(...)
    Test->>Context: exit()
```

**Section sources**
- [app/src/test/kotlin/com/chmouel/liseur/reader/PageSwapsForkTest.kt:1-347](file://app/src/test/kotlin/com/chmouel/liseur/reader/PageSwapsForkTest.kt#L1-L347)
- [app/src/main/kotlin/com/chmouel/liseur/translate/PageSwaps.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageSwaps.kt)
- [gradle/libs.versions.toml:32-33](file://gradle/libs.versions.toml#L32-L33)
- [gradle/libs.versions.toml:76](file://gradle/libs.versions.toml#L76)
- [app/build.gradle.kts:341](file://app/build.gradle.kts#L341)

### Schema Migration Correctness
Migration coverage is centered in `MigrationTest`, which uses `androidx.room.testing.MigrationTestHelper` backed by a `robolectric` runner. Each released schema is opened and then migrated forward to the latest version via `helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)`. A companion constant holds the latest schema number (`91`) and is kept in step with the `version` declared on `LiseurDatabase`. Additional tests insert representative rows for specific versions (for example, migration 70→latest, migration 71→latest, migration 76→latest) and assert that sensitive data — positions, peaks, status revisions, typography overrides, contributor flags, pending progression — survives the upgrade path intact.

How schemas reach the tests:
- KSP writes every exported schema into `app/schemas/<DatabaseClassName>/<number>.json` during compilation.
- `app/build.gradle.kts` adds those assets to the `debug` source set's assets directory, so under Robolectric the merged assets include them.
- `ksp` is configured with `room.schemaLocation` pointing at `schemas`.

This design means a migration that silently drops a column can be caught on CI before any user upgrades.

**Gap analysis**: the comment inside `MigrationTest` states that twelve schemas were exported and that none of them were ever opened again prior to these tests, highlighting the original risk: a migration could remove reading-position data and no one would notice until a user upgraded. In the current codebase, all 91 schemas are replayed, but there is no dedicated assertion that guarantees the total count of generated schema files matches the maximum database version. If a manual migration update misses incrementing the schema version, the loop still runs up to `LATEST`, so the failure would appear elsewhere. Explicitly asserting schema count would strengthen this guarantee.

```mermaid
flowchart TD
    Start(["Run MigrationTest"]) --> ReadSchemas["Load exported schemas<br/>from debug assets"]
    ReadSchemas --> OpenOld["Open database at each 'from' version"]
    OpenOld --> RunMigrations["runMigrationsAndValidate(...)"]
    RunMigrations --> AssertData{"Data survived?"}
    AssertData -->|Yes| NextVersion{"More versions?"}
    AssertData -->|No| Fail["Fail the test"]
    NextVersion -->|Yes| OpenOld
    NextVersion -->|No| Pass(["All migrations validated"])
    Fail --> End(["Exit non-zero"])
    Pass --> End
```

**Diagram sources**
- [app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt:1-200](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L1-L200)
- [app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt:2290-2328](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L2290-L2328)
- [app/build.gradle.kts:287-295](file://app/build.gradle.kts#L287-L295)

**Section sources**
- [app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt:1-200](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L1-L200)
- [app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt:2290-2328](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L2290-L2328)
- [app/build.gradle.kts:287-295](file://app/build.gradle.kts#L287-L295)

### Non-Build Verification Utilities under `tests/`
The `tests/` directory is intentionally outside the build: it is not compiled into APKs and does not run as Gradle unit tests. Instead, it contains shell scenarios driven over ADB and invoked through `tests/run-all` or the `make e2e` target. These scenarios prove behavior that only appears on a device: timing, connectivity, and the reader actually appearing. They print one `PASS`/`FAIL`/`SKIP` line per check and exit `0` when everything passed, `3` when the scenario skipped itself (preconditions unmet), and a non-zero value otherwise. Skipping is deliberately separate so a device that tested nothing is never reported as green.

- **BookOrbit parser smoke test** (`tests/bookorbit/ParserSmoke.java`): a standalone Java class executed under `app_process` on a disposable emulator. It reflects into production classes (`BookOrbitEpubPackage`, `BookOrbitCfi`) and exercises OPF package parsing, XHTML spine parsing, entity handling, charset variants, disallowed entities, disallowed external DTDs, and CFI serialization retention. No instrumentation dependencies or installation over the reader are needed. The captured fixture is referenced alongside it.
- **Capture fixture** (`tests/bookorbit/capture.html`): an HTML fixture accompanying the smoke test for spine parsing edge cases.
- **Device helper script** (`tests/lib/device.sh`): shared plumbing for scenarios. It provides output helpers (`die`, `step`, `note`, `ok`, `bad`, `skip`, `report`), an `adb` wrapper pinned to the chosen serial, SQL querying through `run-as` with SQL and shell quoting helpers, server diversion helpers (`set_server_url`, `divert_server_to`, `assert_address_dark`), airplane mode queries, device clock readings, book picking helpers, and timed open assertions. Every scenario is expected to restore state using `trap restore EXIT`, so subsequent users are not left with blackhole addresses. Unreachable-server tests use a reserved address (`192.0.2.1`, TEST-NET-1) instead of private ranges.

```mermaid
sequenceDiagram
    participant User as "Developer / Agent"
    participant Runner as "tests/run-all"
    participant Scenario as "Scenario script"
    participant DeviceLib as "lib/device.sh"
    participant ADB as "ADB on device"
    participant Reader as "Reader app (debug build)"

    User->>Runner: execute tests/run-all [-s SERIAL]
    Runner->>Scenario: iterate executable scripts
    Scenario->>DeviceLib: parse_common_args / require_device
    DeviceLib->>ADB: adb devices / pm path APP_ID
    Scenario->>DeviceLib: divert_server_to("http://192.0.2.1:...")
    DeviceLib->>ADB: ping + check proxies/PAC
    Scenario->>ADB: query(sql) on liseur.db
    Scenario->>Reader: start reader + measure open time
    Scenario->>ADB: expect_open_under / take_oracle
    Scenario->>DeviceLib: trap restore EXIT
    Scenario-->>User: PASS/FAIL/SUMMARY and exit code
```

**Diagram sources**
- [tests/README.md:1-126](file://tests/README.md#L1-L126)
- [tests/lib/device.sh:1-200](file://tests/lib/device.sh#L1-L200)

**Section sources**
- [tests/README.md:1-126](file://tests/README.md#L1-L126)
- [tests/lib/device.sh:1-200](file://tests/lib/device.sh#L1-L200)
- [tests/bookorbit/ParserSmoke.java:1-91](file://tests/bookorbit/ParserSmoke.java#L1-L91)
- [tests/bookorbit/capture.html](file://tests/bookorbit/capture.html)

### Unit Testing Practices
- **Coroutines**: Shared tests use `runBlocking` for simple synchronous harness entry points and `kotlinx.coroutines.test` facilities. Many view-model and state-flow tests set `Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))` before exercising work, so scheduled work advances deterministically without wall-clock waits.
- **Robolectric**: Tests needing an Android `Application` context annotate classes with `@Config(sdk = [35], application = Application::class)` and `@RunWith(RobolectricTestRunner::class)`. Both FOSS and Play reporting tests follow this pattern.
- **Room in-memory testing**: `MigrationTest` builds an in-memory database through `MigrationTestHelper` and runs the complete forward migration chain. Other DAO-oriented tests construct Room databases in memory with explicit migration lists.
- **Fake HTTP responses**: `mockwebserver3.MockWebServer` is used extensively across the `test` source set to fake OKHTTP-based clients. Responses are enqueued and requests are captured with `takeRequest(...)`. Some tests start servers bound to `127.0.0.1` on port `0` to obtain a free port, while others use `.use { }` to auto-close. TLS-capable setups route a client through `MockWebServer` for HTTPS paths.
- **Controlled clocks**: Where timing matters, tests rely on the coroutine scheduler rather than real clocks, so assertions pin down exactly when work executes relative to other jobs.
- **Isolated JS environments**: The Rhino-backed PageSwaps test uses one `Context` per logical page and closes it through `AutoCloseable.use { }`, ensuring `Context.exit()` is always called even when assertion exceptions propagate. Scripts that declare `const` variables are rewritten to `var` before evaluation so names do not collide across loop iterations inside a single scope.

**Section sources**
- [app/src/testPlay/kotlin/com/chmouel/liseur/insights/ReportingTest.kt:1-200](file://app/src/testPlay/kotlin/com/chmouel/liseur/insights/ReportingTest.kt#L1-L200)
- [app/src/testFoss/kotlin/com/chmouel/liseur/insights/FossReportingTest.kt:1-29](file://app/src/testFoss/kotlin/com/chmouel/liseur/insights/FossReportingTest.kt#L1-L29)
- [app/src/testFoss/kotlin/com/chmouel/liseur/insights/LocalCrashReportTest.kt:1-61](file://app/src/testFoss/kotlin/com/chmouel/liseur/insights/LocalCrashReportTest.kt#L1-L61)
- [app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt:1-200](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L1-L200)
- [app/src/test/kotlin/com/chmouel/liseur/reader/PageSwapsForkTest.kt:30-100](file://app/src/test/kotlin/com/chmouel/liseur/reader/PageSwapsForkTest.kt#L30-L100)
- [app/build.gradle.kts:216-262](file://app/build.gradle.kts#L216-L262)

## Dependency Analysis
The test dependency graph is intentionally narrow: only the production code, JUnit, coroutines-test, MockWebServer, OkHttp with TLS, Robolectric, Room testing, Rhino, and `androidx.test.core` are pulled in. Play-only and FOSS-only symbols are gated by flavor dimensions rather than runtime branches inside tests.

```mermaid
graph LR
    JUnit["junit:junit"]
    Coroutines["kotlinx-coroutines-test"]
    MockWeb["okhttp3/mockwebserver3-junit4"]
    Tls["okhttp3/okhttp-tls"]
    Robo["org.robolectric:robolectric"]
    RoomTest["androidx.room:room-testing"]
    AndroidxTest["androidx.test:core"]
    Rhino["org.mozilla:rhino"]

    Test["shared test source set"] --> JUnit
    Test --> MockWeb
    Test --> RoomTest
    Test --> Robo
    Test --> AndroidxTest
    Test --> Coroutines
    Test --> Rhino

    PlayOnly["Play-only test source set"] --> Coroutines
    PlayOnly --> MockWeb
    PlayOnly --> Tls
```

**Diagram sources**
- [app/build.gradle.kts:316-359](file://app/build.gradle.kts#L316-L359)
- [app/build.gradle.kts:341](file://app/build.gradle.kts#L341)
- [gradle/libs.versions.toml:60-103](file://gradle/libs.versions.toml#L60-L103)

Execution is orchestrated through Gradle tasks exposed by the Makefile:
- `make test` runs `testFossDebugUnitTest` and `testPlayDebugUnitTest`, ensuring both distributions are exercised — including `PageSwapsForkTest`.
- `make test-fast` runs only `testPlayDebugUnitTest`.
- `make check` chains tests, lint, both flavored debug builds, and release tool checks.
- `make e2e` runs the `tests/run-all` device scenarios, but deliberately keeps them out of `check` so developers are not forced to provide a device for ordinary PR checks.

**Section sources**
- [Makefile:42-55](file://Makefile#L42-L55)
- [Makefile:115-144](file://Makefile#L115-L144)
- [app/build.gradle.kts:216-295](file://app/build.gradle.kts#L216-L295)

## Performance Considerations
Two settings matter most for test throughput:

- `isIncludeAndroidResources = true` allows production classes that log via `android.util.Log` to call logging stubs rather than throwing, keeping tests fast and avoiding noisy exceptions.
- `test.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)` schedules suites independently because each suite owns its own `MockWebServer` and in-memory Room instance. Parallelism speeds up CI without coupling suites.

A consequence is that tests must not share mutable global state such as a static web server or a singleton database across suites. Suites that need to control time should use the coroutine scheduler instead of sleeping. The Rhino-backed PageSwaps tests additionally hold one JavaScript `Context` per page and close it explicitly, so the interpreter shutdown cost stays proportional to the number of pages tested rather than accumulating across the suite.

## Troubleshooting Guide

**Common CI failures**
- A missing device causes `make e2e` to fail early. The device scenarios require a debug build installed and a seeded library; run `make reset` and `make emulator` first.
- Multiple attached devices confuse `require_device`; pass `-s <serial>` explicitly.
- Schemas not found under Robolectric indicate the `debug` assets directory was not registered. Re-adding the asset source dir resolves this, as done for the `debug` source set.
- Instrumentation tests are deliberately absent from `check`. The README and ROADMAP note that instrumented testing requires an `androidTest` source set, `room-testing`, and device plumbing — adding one changes what CI installs and how long `check` takes.

**Flaky coroutines tests**
- Do not assert immediately after launching a coroutine whose work may run later. Use `UnconfinedTestDispatcher` with the provided `testScheduler` and set `Dispatchers.setMain(...)` so subsequent work steps deterministically.
- Avoid `Thread.sleep`-based polling. The reporting tests demonstrate the preferred shape: enqueue a request, advance/flush, and poll `takeRequest` with a bounded deadline, joining worker threads explicitly.
- Always join workers you started inside a test and reset `Thread.getDefaultUncaughtExceptionHandler` afterwards so one suite does not influence the next.

**Robolectric environment quirks**
- Any test that needs `Context` or `Application` must annotate with `@Config(sdk = [35], application = Application::class)` and `@RunWith(RobolectricTestRunner::class)`.
- Resources returned by platform APIs return defaults unless `isReturnDefaultValues = true` is set globally, which is why the project enables it.
- Database JSON schemas must exist on the debug assets path, because Robolectric resolves assets through the merged variant assets.

**Rhino-backed fork tests**
- Script-level `const` declarations are rewritten to `var` before evaluation; introducing a top-level `const` in a freshly generated PageSwaps script will still be rewritten, but a name reused across multiple `sync` calls on the same `Context` will collide without the rewrite. When changing the generated script, avoid relying on nested scopes hiding duplicate declarations.
- `Context.enter()` pairs with `Context.exit()`; every test uses `Page("...").use { }` so `close()` invokes `exit()` even when assertions throw. Adding a test that opens a context manually must obey the same pair.
- `pageScript(...)` rewrites bare `const` tokens via regex; if future generated code relies on actual `const` semantics, adjust the replacement instead of bypassing it.

**Non-build scenarios**
- A scenario that touches sync must have a `remote_server` row. Scenarios skip themselves (exit code `3`) when the precondition is unmet rather than failing.
- Always restore state in an `EXIT` trap: restore airplane mode, stop the app before writing the database, verify the write, and avoid leaving a dead server address behind.

**Section sources**
- [tests/README.md:1-126](file://tests/README.md#L1-L126)
- [tests/lib/device.sh:1-200](file://tests/lib/device.sh#L1-L200)
- [app/build.gradle.kts:216-262](file://app/build.gradle.kts#L216-L262)
- [app/build.gradle.kts:287-295](file://app/build.gradle.kts#L287-L295)
- [app/src/test/kotlin/com/chmouel/liseur/reader/PageSwapsForkTest.kt:30-100](file://app/src/test/kotlin/com/chmouel/liseur/reader/PageSwapsForkTest.kt#L30-L100)

## Conclusion
The testing strategy separates concerns by flavor and execution surface: shared unit tests validate core logic, FOSS-only tests guard distribution-level privacy guarantees, Play-only tests validate services unavailable to FOSS builds, and the `tests/` scenarios prove device-bound behavior through a controlled ADB harness. Schema migrations are replayed from every published schema version, catching silent data loss on upgrade. The main gap is the lack of an explicit assertion that the generated schema file count equals the maximum database version, plus the absence of an instrumented `androidTest` source set.

For the fork's styled-span pipeline specifically, `PageSwapsForkTest` now covers the three public entry points — `sync`, `shownWords`, and `setColors` — plus dialogue italics, shown-offset computation, wrapped-piece read-once behavior, color injection, and weak-italic font fallback, all against a lightweight Rhino DOM so upstream `PageSwapsTest` remains unaffected. Following the checklist below keeps new tests deterministic, fast, and CI-friendly.

## Appendices

### Practical Checklist for Writing a New Test
- Pick the right source set:
  - `app/src/test` for logic that is identical across distributions, including fork helpers that must also validate upstream-compatible behavior.
  - `app/src/testFoss` for constraints that must hold on F-Droid/GitHub builds (for example, reporting cannot be enabled retroactively).
  - `app/src/testPlay` for behavior implemented only in the Play flavor (Drive, Hardcover, Gemini, PostHog).
- Fake network calls:
  - Create a single `MockWebServer` per test case.
  - Enqueue responses before invoking the client.
  - Capture `RecordedRequest`s to assert URL, method, headers, and body.
  - Close the server (preferably with `.use { }`) so ports are released.
- Pin coroutine execution:
  - Set `Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))` when a component dispatches onto the main dispatcher.
  - Use `runTest` or `runBlocking` for the test function.
  - Assert only after the dispatcher has processed the work; join background threads.
- Validate persistence against the same SQL the app ships:
  - Prefer `MigrationTestHelper` for migration paths and in-memory `Room` instances for DAO logic.
  - Seed representative rows for the oldest affected schema version and verify columns that survive upgrades.
- Isolate external interpreters and processes:
  - Give each Rhino `Context` its own `Scriptable` scope, close it through `AutoCloseable.use { }`, and remember `enter()`/`exit()` pairing.
  - Rewrite or avoid `const` collisions inside a reused scope with the existing `pageScript` transformer.
  - Inspect DOM mutations through a stable `querySelector` anchor rather than assuming element identity.
- Avoid real network:
  - Never point a test at an internal service without `assert_address_dark`-style verification.
  - Reserve unreachable addresses on TEST-NET ranges rather than `10.x` or `192.168.x`.
- Keep results deterministic:
  - Record a controlled clock via the coroutine scheduler instead of wall time.
  - Restore anything mutated (airplane mode, app data, temporary files) in an `EXIT` trap for device scenarios.
- Confirm the task:
  - Verify the suite runs with `testFossDebugUnitTest` and `testPlayDebugUnitTest`.
- Add a Rhino-backed fork test when the change alters the PageSwaps styled-span generation:
  - Drive `PageSwaps.sync`, `shownWords`, or `setColors` from a single-page `Page` fixture.
  - Assert both visual result (`pieces(selector)`) and side effects (`styleAttrs(selector)`).
  - Cover the clear-path with `setColors(null, null)` so removal of injected spans is tested too.