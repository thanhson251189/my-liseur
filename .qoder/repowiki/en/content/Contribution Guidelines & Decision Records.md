# Contribution Guidelines & Decision Records

<cite>
**Referenced Files in This Document**
- [MY_CHANGES.md](file://MY_CHANGES.md)
- [AGENTS.md](file://AGENTS.md)
- [DEVELOPER.md](file://DEVELOPER.md)
- [.github/pull_request_template.md](file://.github/pull_request_template.md)
- [docs/adr/0001-advanced-reading-menu.md](file://docs/adr/0001-advanced-reading-menu.md)
- [app/src/main/kotlin/com/chmouel/liseur/myupdate/MyForkVersion.kt](file://app/src/main/kotlin/com/chmouel/liseur/myupdate/MyForkVersion.kt)
- [gradle/libs.versions.toml](file://gradle/libs.versions.toml)
</cite>

## Table of Contents

1. Introduction
2. Project Structure
3. Core Contribution Contracts
4. Architecture Overview
5. Detailed Component Analysis
6. Dependency Analysis
7. Performance and Fork Safety Considerations
8. Pull Request Review Checklist
9. Conclusion

## Introduction

This guide describes how to contribute to the project while keeping the upstream repository stable and fork-specific work isolated. Three contracts interact here:

- **Upstream development** follows layered Kotlin code, Jetpack Compose UI, Room persistence, DataStore preferences, and Gradle flavors.
- **Fork features** must live in isolated boxes and attach to the original code through the narrowest possible hooks.
- **Architectural decisions** are recorded as numbered ADR files under `docs/adr/`, which describe why a design was chosen and link the decision to the affected source.

The most important constraint is that every change must remain compatible with the free and open-source edition and reproducible by F-Droid. The release artifacts distinguish a production-grade upstream build from this fork’s independent release series.

## Project Structure

Contribution work is organized around four practical areas:

| Area | Primary location | What you should edit |
|---|---|---|
| Fork contribution contract | `MY_CHANGES.md` | Feature index, fork hook table, release identifiers, and the per-feature detail template |
| Per-feature documentation | `docs/fork/<name>.md` | One file per feature explaining implementation, tested scenarios, limitations, and removal steps |
| Upstream developer rules | `AGENTS.md` and `DEVELOPER.md` | Build commands, flavor boundaries, dependency policy, testing flow, signing behavior, and high-risk invariants |
| Architectural decisions | `docs/adr/` | Numbered records explaining long-lived design choices and their consequences |

The `docs/release-notes/` directory holds one markdown file per upstream version. It is the input for store listing changelogs, so its contents should be accurate, user-facing, and linked to pull requests. Brand assets belong under `docs/brand/` and should not be replaced or duplicated without understanding their downstream use.

```mermaid
flowchart TD
    Upstream["Upstream Codebase"] --> Domain["domain models<br/>and framework-free business rules"]
    Domain --> Repository["data repositories<br/>Room and network adapters"]
    Repository --> ViewModel["ViewModel state and flows"]
    ViewModel --> ComposeScreen["Jetpack Compose screens"]
    ComposeScreen --> Navigation["navigation routes and destinations"]
    ForkFeature["Isolated fork feature"] --> MinimalHook["Minimum Fork hook comment"]
    MinimalHook --> Upstream
    VersionFiles["versionCode<br/>versionName<br/>FORK_BUILD"] --> ReleaseContract["Fork release contract"]
    ReleaseContract --> Signing["Independent fork signature"]
```

**Diagram sources**
- [AGENTS.md:1-159](file://AGENTS.md#L1-L159)
- [DEVELOPER.md:1-60](file://DEVELOPER.md#L1-L60)
- [MY_CHANGES.md:1-50](file://MY_CHANGES.md#L1-L50)
- [app/src/main/kotlin/com/chmouel/liseur/myupdate/MyForkVersion.kt:1-35](file://app/src/main/kotlin/com/chmouel/liseur/myupdate/MyForkVersion.kt#L1-L35)

### Upstream Layers

Add new features by following the existing layering:

1. **Domain model.** Represent the behavior-independent data shape and any validation or transformation rules. Keep the domain free of Android, compose, repository, or presentation concerns.
2. **Data repository.** Implement data access behind a stable interface. Room migrations belong in `app/schemas/`, and new databases need separate schema versions.
3. **ViewModel.** Hold observable state with `StateFlow`. Avoid calling Android resources directly from composables; expose plain state instead.
4. **Compose screen.** Present the state produced by the ViewModel and translate user interaction into actions on the same layer below.
5. **Navigation route.** Register a destination only if it needs its own navigation identity; fold simple controls into an existing sheet when appropriate.

### Branching and Flavor Separation

- `play` adds Google Play-only services under `app/src/play/` and its test set under `app/src/testPlay/`.
- `foss` builds must never find those symbols, nor proprietary SDKs that widen what they send.
- Shared logic stays in `main`; flavor-specific implementations replace only the parts each store requires.

**Section sources**
- [AGENTS.md:1-159](file://AGENTS.md#L1-L159)
- [DEVELOPER.md:1-60](file://DEVELOPER.md#L1-L60)

## Core Contribution Contracts

### Developer Coding Conventions

Follow these conventions before changing code:

| Concern | Rule |
|---|---|
| Build tooling | Use the Gradle wrapper with JDK 17; do not install an unrelated system Gradle. |
| Daily checks | Run the focused unit test, lint, and debug build for the touched flavor first. |
| Flavor gating | Play-only calls stay under `app/src/play/`. Never introduce Play dependencies where `foss` resolves them. |
| Test boundary | Keep pure logic JVM-testable; use `Dispatchers.IO` for blocking work inside a dedicated client. |
| Compose | Use `stringResource(...)`, not `context.getString(...)`; use platform locale through composition locals rather than `Locale.getDefault()`. |
| Strings | Add English text in the same change and update the supported locales. Mark brand names non-translatable. |
| Persistence | Use `StateFlow`, Room migrations, and DataStore. New schemas must export JSON files to `app/schemas/`. |
| Package boundaries | Call provider behavior through remote contracts and routers rather than branching on server kind at call sites. |
| Documentation | Link an existing ADR instead of restating its rationale; keep `DEVELOPER.md` short and action-oriented. |

### Commit and Style Expectations

- Keep commits focused on a single responsibility.
- Do not format or refactor unrelated legacy files.
- Preserve unrelated working-tree changes.
- Add tests only where they protect changed behavior; suggest broader coverage outside the commit.
- Remove private data, credentials, copyrighted books, generated artifacts, and generated build outputs.
- PostHog identifiers, Play Console links, project IDs, and crash-report IDs belong in secure configuration, not issues or PR comments.
- Tag a full CI run only when a local check could not cover a real risk.

**Section sources**
- [AGENTS.md:1-159](file://AGENTS.md#L1-L159)
- [DEVELOPER.md:1-60](file://DEVELOPER.md#L1-L60)

## Architecture Overview

```mermaid
graph TB
    User["User"] --> Screen["Compose screen"]
    Screen --> VM["ViewModel with StateFlow"]
    VM --> Service["Repository service layer"]
    Service --> RoomDB[("Room database")]
    Service --> Network["Network adapter"]
    Screen --> Settings["DataStore settings"]
    ForkBox["Fork feature module"] --> Hooks["Minimal fork hooks"]
    Hooks --> VM
    Hooks --> Screen
    Hooks --> Service
    ADR["docs/adr"] --> Design["Accepted architectural decision"]
    Design --> Hook["Fork hook contract"]
```

The fork box does not replace core architecture. It owns its models, repositories, services, and UI, then connects through small documented hooks. Every such connection belongs in the fork hook table of `MY_CHANGES.md`, so an upstream rebase can be verified by comparing actual code changes against that table.

**Diagram sources**
- [MY_CHANGES.md:1-50](file://MY_CHANGES.md#L1-L50)
- [AGENTS.md:1-159](file://AGENTS.md#L1-L159)

## Detailed Component Analysis

### Fork Contribution Contract

A fork feature is introduced in three mandatory steps:

1. Write the feature in an isolated box or module.
2. Attach it to upstream code through the minimum required hook, marked clearly.
3. Create `docs/fork/<name>.md` and add a row to the fork feature index.

#### Isolated Boxes

Each feature should have its own namespace, settings group, database prefix, background-service scope, and resource overlay whenever ownership can be separated cleanly. The goal is a reversible package rather than scattered edits.

#### Minimum Hook Points

Use explicit fork hook markers where the feature must observe or extend existing behavior. Examples already exist in reader integration points, translation pipelines, read-aloud controllers, library menu entry points, navigation routes, and settings rows. These markers let a future contributor identify exactly what an upstream patch may touch.

The table below summarizes the primary hook locations and responsibilities.

| Hook area | Purpose | Typical concern |
|---|---|---|
| Reader lifecycle | Observe page, selection, and reading progress | Translation, focus mode, pre-translation, annotation extension |
| Read-aloud pipeline | Extend speed, retry, output, or service behavior | Speed slider, background scheduling, headset toggle |
| Library entry point | Open fork screens without touching the base library state machine | Web novel tab, import utility, feature launcher |
| Navigation routes | Register new destinations safely | Route name collision, deep-link compatibility, back handling |
| Settings rows | Provide a feature switch exposed through existing preference trees | Preference key stability, default value, migration path |
| Translation providers | Choose or wrap an engine without replacing the provider contract | Model selector, preprocessing, context window |
| Update controller | Compare fork releases and verify assets | Version label, APK naming, digest verification, flavor match |

#### Versioning Contract

Every fork release bumps three values together:

| Value | Location | Requirement |
|---|---|---|
| `versionCode` | Gradle application block | Strictly increases so upgrades succeed. |
| `versionName` | Gradle application block | Matches the GitHub tag and the release note filename. |
| `FORK_BUILD` | Build configuration consumed by update comparison | Increases with every fork release and participates in installed-version ordering. |

The installed version combines `versionName` and `FORK_BUILD`, because older fork tags may lack the embedded build number. Comparison reads the numeric triple from `versionName`, supplements missing fork information with `FORK_BUILD`, and parses release tags such as `v<upstream>-fork.<number>`.

Do not bump these values independently. A higher `versionCode` without a corresponding fork release tag would allow upgrade detection against stale metadata.

#### Identifiers and Signing

Since `v0.39.0-fork.7`:

- Production fork identifier remains `com.chmouel.liseur.fork`.
- Development flavor identifier remains `com.chmouel.liseur.fork.dev`.
- Application `namespace` remains `com.chmouel.liseur`.
- Display name keeps the fork-specific form.
- Signing always uses the fork keystore alias recorded in `keystore.properties`.

Never create a temporary production release without verifying the certificate fingerprint with `apksigner`. Changing the signing key permanently breaks over-the-air upgrades for devices already running the fork.

```mermaid
sequenceDiagram
    participant App as "Installed Fork App"
    participant API as "GitHub Releases API"
    participant Parse as "Release Parser"
    participant Compare as "Version Comparison"
    participant Download as "APK Download"
    participant Verify as "SHA-256 and Signature Verification"
    participant Store as "Package Manager"

    App->>API: "GET latest fork release"
    API-->>Parse: "Draft, prerelease, asset list, body"
    Parse->>Compare: "Parsed MyForkVersion"
    Compare->>Compare: "Resolve versionName and FORK_BUILD"
    alt "No newer release or no matching flavor asset"
        Compare-->>App: "No update"
    else "Newer fork release exists"
        Download->>Verify: "Download APK and optional digest"
        Verify->>Verify: "Validate https and SHA-256"
        Verify->>Store: "Prompt installation after authorization"
    end
```

**Diagram sources**
- [app/src/main/kotlin/com/chmouel/liseur/myupdate/MyForkVersion.kt:1-143](file://app/src/main/kotlin/com/chmouel/liseur/myupdate/MyForkVersion.kt#L1-L143)
- [MY_CHANGES.md:40-120](file://MY_CHANGES.md#L40-L120)

**Section sources**
- [MY_CHANGES.md:1-120](file://MY_CHANGES.md#L1-L120)
- [app/src/main/kotlin/com/chmouel/liseur/myupdate/MyForkVersion.kt:1-143](file://app/src/main/kotlin/com/chmouel/liseur/myupdate/MyForkVersion.kt#L1-L143)

### Adding a New Feature Using the Layered Pattern

Use this step-by-step process:

1. Start from an existing ADR or issue to record the problem.
2. Draft the feature detail in `docs/fork/<name>.md` using the standard template.
3. Define the domain model and repository contract without importing UI code.
4. Add Room entities, DAOs, and migration classes only if persistence is involved.
5. Place behavior in a ViewModel with `StateFlow`.
6. Create the Compose screen behind an existing navigation route unless navigation itself changes.
7. Expose settings through the existing preference tree.
8. Connect to upstream code only through documented `Fork hook` comments.
9. Add unit tests for pure logic and instrumented tests where behavior depends on Android or filesystem state.
10. Update the feature index table in `MY_CHANGES.md`.
11. Add store listing screenshots to the correct fastlane language directory and update `docs/screenshots.md` when visual content changes.

```mermaid
flowchart TD
    Idea["New idea or reported gap"] --> ADR{"Needs lasting architectural impact?"}
    ADR -->|Yes| DraftADR["Draft docs/adr/NNNN.md"]
    ADR -->|No| ForkDoc["Create docs/fork/<feature>.md"]
    DraftADR --> Domain["Add or change domain model"]
    ForkDoc --> Domain
    Domain --> Repository["Implement repository contract"]
    Repository --> ViewModel["Expose StateFlow"]
    ViewModel --> Compose["Add Compose screen or row"]
    Compose --> Hooks["Connect via minimal fork hooks"]
    Hooks --> Tests["Add focused tests"]
    Tests --> Index["Update MY_CHANGES.md feature table"]
    Index --> Check["Run flavor tests, lint, and assemble"]
    Check --> PR["Open pull request"]
```

**Diagram sources**
- [MY_CHANGES.md:20-50](file://MY_CHANGES.md#L20-L50)
- [AGENTS.md:1-159](file://AGENTS.md#L1-L159)

### Required ADR Template and Lifecycle

Open a decision record when a choice affects more than one code path, introduces persistence, changes navigation layout, alters sync semantics, restricts FOSS compatibility, or creates a convention that others will follow. Small spelling fixes, local helper renames, and straightforward bug fixes do not require an ADR.

Required sections:

| Section | Content |
|---|---|
| Title | Short, concrete statement of the decision. |
| Status | `draft`, `proposed`, `accepted`, `deprecated`, or `superseded`. |
| Context | Problem, constraints, alternatives considered, and relevant prior ADRs. |
| Decision | The chosen approach stated plainly. |
| Consequences | Benefits, costs, backward-compatibility risks, test or deployment impact, and rollback expectations. |
| Where | Affected packages, screens, repositories, and config keys. |
| Updates | Later corrections, superseding decisions, or evolved conventions. |

Link the ADR from the feature documentation, `DEVELOPER.md`, and the closest relevant source. An ADR should be reference material: explain the decision, not duplicate current code. When the behavior diverges from the ADR, either update the ADR’s status or close it as superseded rather than leaving conflicting documentation.

**Section sources**
- [docs/adr/0001-advanced-reading-menu.md:1-149](file://docs/adr/0001-advanced-reading-menu.md#L1-L149)
- [AGENTS.md:1-159](file://AGENTS.md#L1-L159)

### Brand Asset Usage

Brand materials under `docs/brand/` should be treated as shared inputs, not copy-paste targets. Before editing them:

1. Confirm whether another store asset, landing-page image, promo render, or README section imports the file.
2. Preserve the original dimensions and aspect ratios required by store metadata.
3. Keep alternate filenames consistent across the repo.
4. Update the screenshot and store documentation when branding visuals change.
5. Never embed unrelated promotional text inside resource strings reserved for product terminology.

For official store media, also review `fastlane/metadata/android/` and `promo/`, because different images target thumbnails, feature graphics, video previews, and regional descriptions.

### Release-Note Contract

Release notes under `docs/release-notes/<version>.md` become public store changelog content. Each file should contain:

| Element | Requirement |
|---|---|
| Filename | Exact version folder and suffix, such as `v<version>.md`. |
| Opening line | Human-readable summary without internal implementation jargon. |
| Sections | Reading, Library, Fixes, Under the hood — whichever categories apply. |
| Links | Pull request numbers or issues where the behavior lives. |
| Flavors | Clear statements about `play` and `foss` differences. |
| Sign-offs | Confirmed behavior verified during release preparation. |

Do not treat release notes as a commit log. Summarize observable user impact. If a fork has its own public release history, document it separately in the fork index; do not inject fork-only binaries into upstream release notes.

### Fork Documentation Contract

Per-feature documentation under `docs/fork/` follows the template in `MY_CHANGES.md`. Every entry needs:

- Feature name and state.
- Purpose.
- Execution flow.
- New files and their responsibilities.
- Original code changes or known missing hooks.
- Verified commands and device outcomes.
- Removal procedure.
- Licensing, limits, and unresolved work.

Also maintain the central fork feature index and hook table in `MY_CHANGES.md`. That index is the merge map used when pulling upstream updates.

## Dependency Analysis

All managed versions live in `gradle/libs.versions.toml`. Dependencies must come from allowed Maven Central or Google sources and must stay FOSS-compatible except for the explicitly documented exceptions under `play`.

| Dependency category | Rule |
|---|---|
| Core Android libraries | Versions defined centrally; avoid direct inline versions. |
| Compose BOM | Align new composable dependencies with the pinned BOM. |
| Room and KSP | Use the centralized version and run schema export whenever entities change. |
| ML Kit | Play-only; it must not enter the `foss` resolution graph. |
| On-device ML | Restricted to fork-specific code where justified and documented. |
| PostHog | Play-only analytics exception; privacy and allowlist docs must stay synchronized. |
| Fork assets | ONNX runtime and other fork-only modules must remain excluded from shared upstream wiring. |

```mermaid
graph LR
    TOML["gradle/libs.versions.toml"] --> AGP["Android Gradle Plugin"]
    TOML --> Compose["Compose BOM"]
    TOML --> Room["Room and KSP"]
    TOML --> OkHttp["HTTP clients"]
    TOML --> Media3["Media and playback"]
    TOML --> Coil["Image loading"]
    TOML --> PlayOnly["Play-only libraries"]
    TOML --> ForkOnly["Fork-only libraries"]
    PlayOnly --> PlaySrc["app/src/play/*"]
    ForkOnly --> ForkSrc["Fork feature modules"]
    PlaySrc --> AppModules["Build variants"]
    ForkSrc --> AppModules
```

**Diagram sources**
- [gradle/libs.versions.toml:1-103](file://gradle/libs.versions.toml#L1-L103)
- [AGENTS.md:1-159](file://AGENTS.md#L1-L159)

**Section sources**
- [gradle/libs.versions.toml:1-103](file://gradle/libs.versions.toml#L1-L103)
- [AGENTS.md:1-159](file://AGENTS.md#L1-L159)

## Performance and Fork Safety Considerations

Fork contributions frequently cross performance-sensitive boundaries:

- **Translation pipelines.** Avoid repeated tokenization or redundant encoder runs. Cache stable intermediate results keyed by input, model identity, and context options. Reject malformed outputs before exposing partial translations.
- **Read-aloud scheduling.** Do not hold wake locks longer than necessary and respect foreground-work duration limits. Pause/resume must preserve counters and position.
- **Large-network sources.** For paginated catalogues and multi-page chapters, resolve relative links against the book URL directory and deduplicate titles safely.
- **Disk I/O.** Validate checksums before committing downloaded assets. Keep atomic swaps for `.part` and metadata files so interrupted downloads cannot corrupt installed models.
- **Database growth.** Prefer bounded caches, LRU chapter buffers, and separate databases for large fork features. Export updated Room schema after any entity migration.
- **Build reproducibility.** Keep packaging flags aligned with F-Droid requirements and avoid non-deterministic cache placement.

Always verify the smallest possible subset first. Then run both flavors before considering a contribution complete.

## Pull Request Review Checklist

Reviewers should validate the checklist below against the pull request:

### Unit and Instrumented Testing

- [ ] Focused JVM tests for changed pure logic exist and pass.
- [ ] `testPlayDebugUnitTest` and `testFossDebugUnitTest` pass where the change crosses flavors.
- [ ] Instrumented tests cover Room migrations and storage assumptions where applicable.
- [ ] Real-device or emulator verification ran for reader, UI, download, translation, or TTS behavior.
- [ ] The failing-checker case is described explicitly if a check was skipped.

### Migration and Upgrade Safety

- [ ] Room schema JSON files are present and incremented correctly.
- [ ] Migration handles existing installs, including empty and partially migrated rows.
- [ ] Preferences and caches survive app update, rotation, process death, and setting toggles.
- [ ] Fork version identifiers and labels remain ordered correctly.

### Docs and Store Assets

- [ ] `docs/fork/<feature>.md` matches the implemented behavior.
- [ ] `MY_CHANGES.md` contains a current hook table entry.
- [ ] Any new strings appear in all supported locales.
- [ ] Store assets and screenshots reflect the final UI.
- [ ] `docs/release-notes/<version>.md` accurately reflects the released behavior.

### Flavor-Gating and FOSS Compatibility

- [ ] Play-only APIs are compiled only under `app/src/play/`.
- [ ] No proprietary SDK leaks into `foss` resolution or manifest entries.
- [ ] Analytics, telemetry, and third-party endpoints are gated where required.
- [ ] Packaging flags still allow byte-for-byte reproduction by F-Droid.

### Security and Signing

- [ ] No credentials, API keys, keystore paths, or PostHog identifiers were committed.
- [ ] Fork release signs with the fork keystore alias.
- [ ] `versionCode`, `versionName`, and `FORK_BUILD` were bumped together.
- [ ] APK flavor name, HTTPS URLs, and optional SHA-256 digests are validated.

**Section sources**
- [.github/pull_request_template.md:1-25](file://.github/pull_request_template.md#L1-L25)
- [AGENTS.md:1-159](file://AGENTS.md#L1-L159)
- [MY_CHANGES.md:1-120](file://MY_CHANGES.md#L1-L120)

## Conclusion

Good contributions preserve three things:

1. The upstream layered structure of domain, repository, ViewModel, and Compose screen.
2. Fork work inside isolated boxes attached through minimal, documented hooks.
3. A clear paper trail consisting of ADRs, feature docs, release notes, and a signed, versioned fork artifact.

Before opening a pull request, ensure the change answers who it affects, what boundary it crosses, how it fails, and how it can be removed. When the answer spans more than one module or package, make the ADR explicit. When it belongs only to this fork, keep the implementation boxed, the hook table honest, and the release identifiers synchronized.