# State Convergence Model

<cite>
**Referenced Files in This Document**
- [ReadingStateMerge.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt)
- [ResumeDecision.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ResumeDecision.kt)
- [LibraryFilters.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt)
- [FinishedState.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/library/FinishedState.kt)
- [ReadingProgress.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt)
- [Book.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt)
- [SyncOps.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/SyncOps.kt)
- [FinishedRuleTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt)
- [ReadingStateMergeTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/domain/ReadingStateMergeTest.kt)
- [ResumeDecisionTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/domain/ResumeDecisionTest.kt)
- [ADR-0072: Reading status choices](file://docs/adr/0072-reading-status-choices.md)
- [ADR-0059: Forget the furthest position](file://docs/adr/0059-forget-the-furthest-position.md)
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

The state-convergence model answers one deceptively simple question that drives three different parts of the app — the reader, the library shelf, and every sync partner: **given where a reader stopped reading, is this book finished?**

Historically this was answered in several independent places, each with its own threshold. That made it possible for a book to appear "finished" on the library shelf while being reported as unread over sync, and for a user who deliberately put a book back on the pile by hand to be re-marked read the moment they reopened it. The single decision point `readingStatusFor(progression, override, partialCoverage)` exists to make all those answers converge on exactly one value.

This document explains:

- How the single decision point chooses between an explicit human intent (the override) and what the raw position implies.
- Why `FINISHED_PROGRESSION = 0.97` is the *only* threshold shared between "is this finished?" and "is this book worth resuming next time."
- Why a recording that covers only part of the narrative can never flip the book to `FINISHED`, no matter how far it goes inside that recording.
- Every enum in the model — `ReadingStatus`, `FinishedOverride`, `ReadingStatusChoice`, and `NarrativeCoverage` — plus their wire-name mappings used against calibre-web/Kobo.
- Concrete resolution examples for progression values `null`, `0.42`, `1.0`, and a half-page fragment under `partialCoverage = true`.
- The business rule that a hand-marked unread book sits at the last page, so `finishedAt = null` cannot distinguish "never finished" from "deliberately marked unread."
- Its relationship to ADR-0072 (reading-status choices) and ADR-0059 (forgetting the furthest position).

## Project Structure

The model lives entirely in a single file, `ReadingStateMerge.kt`, which defines the four enums, the single decision function, the baseline/pull-push contract, and the helper types consumed everywhere else. The consumers are spread across the domain layer and the data layer:

```mermaid
graph TB
    subgraph "Domain layer"
        RSM["ReadingStateMerge.kt<br/>enums + readingStatusFor"]
        RES["ResumeDecision.kt<br/>shouldResume + FINISHED_PROGRESSION"]
        LFI["LibraryFilters.kt<br/>shelfStateFor"]
    end

    subgraph "Data layer"
        FS["FinishedState.kt<br/>applies overrides"]
        RP["ReadingProgress.kt<br/>persisted rows + coverage"]
        BK["Book.kt<br/// derived status accessor"]
        SO["SyncOps.kt<br/>wire coverage field"]
    end

    subgraph "Consumers"
        KSR["KoboSyncRepository.kt"]
        KOM["KomgaSyncRepository.kt"]
        KS["KosyncPositionSync.kt"]
        BO["BookOrbitStatusSync.kt"]
    end

    RSM --> RES
    RSM --> LFI
    RSM --> FS
    RSM --> RP
    RSM --> BK
    RSM --> SO
    RSM --> KSR
    RSM --> KOM
    RSM --> KS
    RSM --> BO
```

**Diagram sources**
- [ReadingStateMerge.kt:1-160](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L160)
- [ResumeDecision.kt:1-46](file://app/src/main/kotlin/com/chmouel/liseur/domain/ResumeDecision.kt#L1-L46)
- [LibraryFilters.kt:1-160](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt#L1-L160)

**Section sources**
- [ReadingStateMerge.kt:1-160](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L160)
- [FinishedRuleTest.kt:1-151](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L1-L151)

## Core Components

The convergence model has four public enums plus one top-level decision function. All callers go through `readingStatusFor`; nothing should compare a bare progression against a magic constant directly.

### `ReadingStatus` — the canonical answer

| Enum Value | `wireName` (calibre-web/Kobo) | Meaning |
|---|---|---|
| `READY_TO_READ` | `ReadyToRead` | No recorded place, or explicitly put back on the pile |
| `READING` | `Reading` | Place recorded, not finished; also the default for unknown wire names |
| `FINISHED` | `Finished` | Reached or was marked finished |
| `WANT_TO_READ` | `ReadyToRead` | Saved for later; maps to the same wire string as `ReadyToRead` |
| `PAUSED` | `Reading` | Temporarily paused; maps to the same wire string as `Reading` |
| `DID_NOT_FINISH` | `Reading` | Intentionally abandoned; maps to the same wire string as `Reading` |

The two-way map is implemented by `ReadingStatus.fromWire(value)`. Any unrecognized wire value falls through to `READY_TO_READ`, which is a deliberate fail-safe rather than an exception — a future status name from a newer server is tolerated instead of crashing older clients.

Note the asymmetry: `WANT_TO_READ` and `READY_TO_READ` both advertise as `ReadyToRead` on the wire, while `PAUSED` and `DID_NOT_FINISH` both advertise as `Reading`. This means the remote side receives the coarsest representation it can express; it does not receive "paused" or "did not finish" as distinct labels. The reverse direction (`fromWire`) therefore cannot recover that granularity.

**Section sources**
- [ReadingStateMerge.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L60)
- [FinishedRuleTest.kt:130-151](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L130-L151)

### `FinishedOverride` — explicit human intent, stored as an ordinal

`FinishedOverride` records what a person said about a book, independently of where their bookmark ended up. It is persisted as an integer column, so its ordinal positions are fixed by test:

| Stored Ordinal | Member | Intent |
|---|---|---|
| 0 | `NONE` | Nobody has said; let the position decide |
| 1 | `FINISHED` | Marked read by hand |
| 2 | `UNREAD` | Put back on the pile by hand |
| 3 | `WANT_TO_READ` | Saved for later |
| 4 | `READING` | Actively reading |
| 5 | `PAUSED` | On hold |
| 6 | `DID_NOT_FINISH` | Abandoned on purpose |

`FinishedOverride.fromStored(value: Int?)` treats any missing or out-of-range index as `NONE`, which is how old backups without a choice row degrade gracefully. The test `the stored numbers are fixed` pins these ordinals so that a future enum reorder cannot silently reinterpret existing rows.

**Section sources**
- [ReadingStateMerge.kt:60-90](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L60-L90)
- [FinishedRuleTest.kt:70-96](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L70-L96)

### `ReadingStatusChoice` — the outbound message, bidirectional with `FinishedOverride`

`ReadingStatusChoice` is what lisez-sync reports as a *status act*. Its `wireName` values are lowercase snake_case strings:

| Choice | `wireName` | Mapped override |
|---|---|---|
| `FINISHED` | `finished` | `FINISHED` |
| `UNREAD` | `unread` | `UNREAD` |
| `AUTOMATIC` | `automatic` | `NONE` (withdraws the explicit choice) |
| `WANT_TO_READ` | `want_to_read` | `WANT_TO_READ` |
| `READING` | `reading` | `READING` |
| `PAUSED` | `paused` | `PAUSED` |
| `DID_NOT_FINISH` | `did_not_finish` | `DID_NOT_FINISH` |

Two conversion helpers keep the two directions consistent:

- `override` property on each member returns the corresponding `FinishedOverride`. Notably, `AUTOMATIC.override` is `NONE` — choosing automatic withdraws the explicit choice and hands control back to the position.
- `ReadingStatusChoice.forOverride(override)` converts a stored override back into the matching choice, again mapping `NONE → AUTOMATIC`.
- `ReadingStatusChoice.fromWire(value)` looks up a wire string and returns `null` when the server sends something the client does not recognize; an unrecognized choice stays pending until superseded or understood.

`FinishedState.setReadingChoice` is the write path that persists a `ReadingStatusChoice` and, for the `UNREAD` case, resets the position; for all other choices the locator and reading history are preserved unchanged.

**Section sources**
- [ReadingStateMerge.kt:100-155](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L100-L155)
- [FinishedState.kt:75-95](file://app/src/main/kotlin/com/chmouel/liseur/data/library/FinishedState.kt#L75-L95)
- [FinishedRuleTest.kt:130-151](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L130-L151)

### `NarrativeCoverage` — FULL vs PARTIAL

`NarrativeCoverage` encodes whether the recording that produced a position actually covers the whole story:

| Member | `wireName` | Meaning |
|---|---|---|
| `FULL` | `full` | Covers the entire narrative |
| `PARTIAL` | `partial` | Covers only part of the narrative |

A missing value is "unknown", which applies to every position from a normal ebook and to every one recorded before coverage information became available. `NARRATIVE_COVERAGE.fromWire(null)` returns `null`, and consumers translate `PARTIAL` into a boolean flag passed as `partialCoverage` down to `readingStatusFor`.

**Section sources**
- [ReadingStateMerge.kt:160-175](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L160-L175)
- [SyncOps.kt:20-35](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/SyncOps.kt#L20-L35)

### `SYNC_CONSENSUS`: Pull, Push, AdoptStatus, InSync

The merge result is sealed so callers can distinguish the four outcomes cleanly:

| Outcome | When |
|---|---|
| `InSync` | Positions agree closely enough, or neither side knows anything |
| `Pull(state)` | Remote state wins |
| `Push(state)` | Local state wins |
| `AdoptStatus(status)` | Remote sent a status-only update with no position; adopt the status but keep the local position |

**Section sources**
- [ReadingStateMerge.kt:200-208](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L200-L208)

## Architecture Overview

The decision flow is intentionally tiny: check the override first, delegate to `forProgression` only if the user hasn't spoken. `FINISHED_PROGRESSION` is declared once in `ResumeDecision.kt` and consumed by both the resume logic and the tests, guaranteeing that "finished" and "not worth resuming" share a threshold.

```mermaid
flowchart TD
    Start(["readingStatusFor(progression, override, partialCoverage)"]) --> CheckOverride{"override != NONE?"}
    CheckOverride -->|"Yes, FINISHED"| ReturnFin["Return FINISHED"]
    CheckOverride -->|"Yes, UNREAD"| ReturnReady["Return READY_TO_READ"]
    CheckOverride -->|"Yes, WANT_TO_READ / READING / PAUSED / DID_NOT_FINISH"| ReturnMatch["Return matched ReadingStatus"]
    CheckOverride -->|"No, NONE"| ForProg["Calling ReadingStatus.forProgression(progression, partialCoverage)"]
    ForProg --> NullCheck{"progression == null or <= 0.0?"}
    NullCheck -->|"Yes"| ReturnReady2["Return READY_TO_READ"]
    NullCheck -->|"No"| PartialCheck{"partialCoverage == true?"}
    PartialCheck -->|"Yes"| ReturnRead["Return READING"]
    PartialCheck -->|"No"| ThresholdCheck{"progression >= FINISHED_PROGRESSION?"}
    ThresholdCheck -->|"Yes"| ReturnFin2["Return FINISHED"]
    ThresholdCheck -->|"No"| ReturnRead2["Return READING"]
    ReturnFin --> End(["Done"])
    ReturnReady --> End
    ReturnMatch --> End
    ReturnReady2 --> End
    ReturnRead --> End
    ReturnFin2 --> End
    ReturnRead2 --> End
```

**Diagram sources**
- [ReadingStateMerge.kt:76-100](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L76-L100)
- [ResumeDecision.kt:38-46](file://app/src/main/kotlin/com/chmouel/liseur/domain/ResumeDecision.kt#L38-L46)

**Section sources**
- [ReadingStateMerge.kt:76-100](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L76-L100)
- [ResumeDecision.kt:1-46](file://app/src/main/kotlin/com/chmouel/liseur/domain/ResumeDecision.kt#L1-L46)

## Detailed Component Analysis

### The Single Decision Point: `readingStatusFor(progression, override, partialCoverage)`

This is the only function any caller should use to answer "is this book finished?". Its contract is:

1. If `override` is an explicit non-`NONE` value, return the exact `ReadingStatus` for that override — regardless of what `progression` says.
2. Only when `override` is `NONE` does the function fall through to `ReadingStatus.forProgression(progression, partialCoverage)`.

The rationale is written into the `FinishedOverride` comment block: a book marked unread by hand sits at the last page, so deriving the status purely from the position would re-mark it finished the instant anything looked at it. Because `finishedAt = null` cannot tell "never finished" apart from "deliberately marked unread", the intent is stored outright as an override.

**Section sources**
- [ReadingStateMerge.kt:60-100](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L60-L100)

### How `FinishedOverride.NONE` delegates to `ReadingStatus.forProgression(...)`

When no human intent is present, the job passes to the static `forProgression(progression, partialCoverage)` helper. Its order matters and is deliberate:

1. `progression == null || progression <= 0.0` → `READY_TO_READ`. An untouched book has no place at all.
2. `partialCoverage` → `READING`. A recording that covers only part of the narrative is never finished, even at its very end.
3. `progression >= FINISHED_PROGRESSION` → `FINISHED`.
4. Otherwise → `READING`.

Because `partialCoverage` is checked before `FINISHED_PROGRESSION`, step 3 is simply never reached when the recording is partial. This is the single guard that implements the business rule stated in ADR-0066: reaching the end of a half-book fragment must not count as reaching the end of the book.

**Section sources**
- [ReadingStateMerge.kt:30-60](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L30-L60)
- [FinishedRuleTest.kt:115-125](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L115-L125)

### `FINISHED_PROGRESSION` as the Shared Threshold

`FINISHED_PROGRESSION` is defined once, at `0.97`, in `ResumeDecision.kt`. The comment there states the reasoning plainly: books rarely end on the last page — acknowledgements, indexes and publisher back matter come after the story, and nobody wants to be dropped back into a colophon.

The symmetry is enforced by design rather than repetition. `shouldResume(candidate)` calls `readingStatusFor(candidate.totalProgression, candidate.override, candidate.partialCoverage).isNextUp()`, and `isNextUp()` returns `false` for `FINISHED`, `PAUSED` and `DID_NOT_FINISH`. Therefore the exact same value that decides "finished" also decides "not offered to carry on with." The test `the same threshold decides finished and worth resuming` asserts both halves: `readingStatusFor(FINISHED_PROGRESSION)` is `FINISHED`, and `shouldResume(candidate(FINISHED_PROGRESSION), ...)` is `false`.

```mermaid
flowchart TD
    Start(["shouldResume(candidate, leftFromReader)"]) --> CandidateNull{"candidate == null?"}
    CandidateNull -->|"Yes"| ReturnFalse1["Return false"]
    CandidateNull -->|"No"| LeftReader{"leftFromReader?"}
    LeftReader -->|"No"| ReturnFalse2["Return false"]
    LeftReader -->|"Yes"| FinishedCandidate{"candidate.finished?"}
    FinishedCandidate -->|"Yes"| ReturnFalse3["Return false"]
    FinishedCandidate -->|"No"| ReadStatus["readingStatusFor(totalProgression, override, partialCoverage)"]
    ReadStatus --> IsNextUp{"status.isNextUp()?"}
    IsNextUp -->|"Yes"| ReturnTrue["Return true"]
    IsNextUp -->|"No"| ReturnFalse4["Return false"]
```

**Diagram sources**
- [ResumeDecision.kt:27-46](file://app/src/main/kotlin/com/chmouel/liseur/domain/ResumeDecision.kt#L27-L46)

**Section sources**
- [ResumeDecision.kt:1-46](file://app/src/main/kotlin/com/chmouel/liseur/domain/ResumeDecision.kt#L1-L46)
- [ResumeDecisionTest.kt:22-42](file://app/src/test/kotlin/com/chmouel/liseur/domain/ResumeDecisionTest.kt#L22-L42)
- [FinishedRuleTest.kt:15-31](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L15-L31)

### Why a Partial Recording Must Never Flip to `FINISHED`

Two separate rules protect this:

1. **The enum itself.** `ReadingStatus.forProgression` short-circuits to `READING` whenever `partialCoverage` is `true`, before it ever evaluates the `FINISHED_PROGRESSION` comparison.
2. **The resume gate.** `shouldResume` feeds the same `partialCoverage` flag through, so a partial recording near its end is treated as unfinished by the resume decision too.

Together these mean a clip, a transcript excerpt, or any source whose coverage is narrower than the full narrative can sit at `1.0` and still be resumable. The opposite direction is equally strict: `readingStatusFor(0.4, FinishedOverride.FINISHED, partialCoverage = true)` returns `FINISHED` — an explicit human mark always outranks the coverage flag.

```mermaid
stateDiagram-v2
    [*] --> Ready
    Ready --> Reading : "position > 0"
    Reading --> Finished : "progression >= 0.97 AND NOT partialCoverage"
    Reading --> Reading : "partialCoverage true, any position"
    Finished --> Ready : "override = UNREAD"
    Note right of Reading
      A partial recording
      stops short of the end
      by design (ADR-0066).
    end note
    Note right of Finished
      Explicit FINISHED
      override wins unconditionally.
    end note
```

**Diagram sources**
- [ReadingStateMerge.kt:30-60](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L30-L60)
- [ResumeDecision.kt:27-46](file://app/src/main/kotlin/com/chmouel/liseur/domain/ResumeDecision.kt#L27-L46)

**Section sources**
- [FinishedRuleTest.kt:115-125](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L115-L125)
- [ResumeDecisionTest.kt:66-83](file://app/src/test/kotlin/com/chmouel/liseur/domain/ResumeDecisionTest.kt#L66-L83)

### Concrete Resolution Examples

The table below shows how a raw progression resolves under each combination. The fourth group demonstrates the half-page fragment case.

| Progression | `partialCoverage` | `override` | Result |
|---|---|---|---|
| `null` | `false` | `NONE` | `READY_TO_READ` — untouched book |
| `null` | `true` | `NONE` | `READY_TO_READ` — nothing is known yet |
| `0.42` | `false` | `NONE` | `READING` — started, not finished |
| `0.42` | `true` | `NONE` | `READING` — partial recording, not finished by definition |
| `0.42` | `false` | `FINISHED` | `FINISHED` — explicit mark wins |
| `0.42` | `false` | `UNREAD` | `READY_TO_READ` — explicit mark wins |
| `0.42` | `false` | `WANT_TO_READ` | `WANT_TO_READ` |
| `0.42` | `false` | `READING` | `READING` |
| `0.42` | `false` | `PAUSED` | `PAUSED` |
| `0.42` | `false` | `DID_NOT_FINISH` | `DID_NOT_FINISH` |
| `1.0` | `false` | `NONE` | `FINISHED` — at and above `0.97` |
| `1.0` | `true` | `NONE` | `READING` — partial coverage blocks finishing at every position |
| `1.0` | `true` | `FINISHED` | `FINISHED` — explicit mark still wins |
| `1.0` | `true` | `UNREAD` | `READY_TO_READ` — explicit mark still wins |
| `1.0` | `false` | `UNREAD` | `READY_TO_READ` — the "sitting at the last page" rule |
| Half-page fragment | `true` | `NONE` | `READING` — the core protection, per ADR-0066 |

The key observation is that `1.0` under `partialCoverage = true` yields `READING`, never `FINISHED`. This is exactly the scenario ADR-0066 describes: a partial recording's endpoint is meaningful relative to the fragment, not to the book.

**Section sources**
- [ReadingStateMerge.kt:30-100](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L30-L100)
- [FinishedRuleTest.kt:15-31](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L15-L31)
- [FinishedRuleTest.kt:115-125](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L115-L125)

### The Unread-at-Last-Page Business Rule

A book that someone marks "unread" is physically placed at the last page. Nothing prevents it: `setFinished(bookUrl, finished = false)` sets the override to `UNREAD` and writes `0.0` as the progression. But the danger zone is the opposite direction — a book sitting at `1.0` that was previously marked `UNREAD`. If status were derived solely from position, reopening the book would observe `1.0`, cross `0.97`, and immediately re-flag it finished. Worse, `finishedAt = null` cannot distinguish "this book was never finished" from "someone marked it unread deliberately", because both leave the timestamp absent.

The override solves this by making the *intent* first-class. `FinishedState.writeStatus` recomputes the status with `readingStatusFor(progression, override, row?.partialCoverage == true)`, so the stored override is re-evaluated on every write pass rather than being frozen alongside a stale flag.

The test `marking a book unread survives it sitting at the last page` verifies the invariant directly: `readingStatusFor(1.0, FinishedOverride.UNREAD)` is `READY_TO_READ`. And `a local unread mark is pushed rather than overwritten` verifies that this intent travels over sync: a local `localUnreadOverride = true` against a remote `FINISHED` produces a `Push(local)` carrying `ReadingStatus.READING`, not an `AdoptStatus(FINISHED)`.

**Section sources**
- [FinishedState.kt:50-95](file://app/src/main/kotlin/com/chmouel/liseur/data/library/FinishedState.kt#L50-L95)
- [FinishedRuleTest.kt:33-68](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L33-L68)
- [FinishedRuleTest.kt:98-113](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L98-L113)

### Wire Mapping Against calibre-web and Kobo Protocols

Calibre-web reports positions as percentages, and Kobo uses a comparable percentage scheme. `ReadingStatus.wireName` is the spelling the protocol expects on the wire:

- `FINISHED` → `Finished`
- `READING` → `Reading`
- `WANT_TO_READ` and `READY_TO_READ` both → `ReadyToRead`
- `PAUSED` and `DID_NOT_FINISH` both → `Reading`

On the way in, `ReadingStatus.fromWire` recognises only `Finished` and `Reading`, defaulting everything else to `READY_TO_READ`. Consumers such as `BookOrbitStatusMapping` perform a richer translation (e.g. `"read"` → `FINISHED`, `"on_hold"` → `PAUSED`, `"abandoned"` → `DID_NOT_FINISH`) and feed the result back through `FinishedOverride`.

`ReadingStatusChoice` carries its own lower-case snake_case wire names (`finished`, `unread`, `automatic`, `want_to_read`, `reading`, `paused`, `did_not_finish`), which are what lisez-sync transmits as status acts.

**Section sources**
- [ReadingStateMerge.kt:1-160](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L160)
- [FinishedRuleTest.kt:130-151](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L130-L151)

### Bidirectional Conversion: `override` / `forOverride`

The pair of conversion points form a closed loop:

- `ReadingStatusChoice.override` turns a message-side choice into a storage-side `FinishedOverride`. `AUTOMATIC` maps to `NONE`, which is the withdrawal of an explicit choice.
- `ReadingStatusChoice.forOverride(override)` turns a stored `FinishedOverride` back into a message-side choice, mapping `NONE → AUTOMATIC`.

Because both maps are exhaustive `when` expressions over the same seven members, the round-tri `forOverride(choice.override)` ≡ `choice` and `forOverride(choice.override).override ≡ choice` are structurally guaranteed. The test suite checks the important individual cases (`AUTOMATIC.override` is `NONE`, and `forOverride(UNREAD).override` is `UNREAD`).

**Section sources**
- [ReadingStateMerge.kt:120-155](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L120-L155)
- [FinishedRuleTest.kt:130-151](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L130-L151)

### NarrativeCoverage: FULL and PARTIAL

`NarrativeCoverage` is intentionally minimal — just `FULL` and `PARTIAL`, each exposing a `wireName` equal to the lowercase enum name, and a `fromWire` parser that returns `null` for unknown input. `NULL` means "unknown": every normal ebook position predates coverage tracking, so treating unknown as `FULL` would be wrong and treating it as `PARTIAL` would be overly cautious.

The flag flows downward through the call stack: `ReadingProgress.narrativeCoverage` derives the boolean `partialCoverage` from `coverage`, `Book.readingStatus` passes it straight through, `FinishedState.writeStatus` passes `row?.partialCoverage == true`, and `ReadingStateMerge.forProgression` short-circuits on it.

**Section sources**
- [ReadingStateMerge.kt:160-175](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L160-L175)
- [SyncOps.kt:20-35](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/SyncOps.kt#L20-L35)
- [ReadingProgress.kt:150-160](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt#L150-L160)

### Class Relationships Across the Model

```mermaid
classDiagram
    class ReadingStatus {
        +READY_TO_READ
        +READING
        +FINISHED
        +WANT_TO_READ
        +PAUSED
        +DID_NOT_FINISH
        +wireName String
        +fromWire(value) ReadingStatus
        +forProgression(progression, partialCoverage) ReadingStatus
    }

    class FinishedOverride {
        +NONE
        +FINISHED
        +UNREAD
        +WANT_TO_READ
        +READING
        +PAUSED
        +DID_NOT_FINISH
        +fromStored(value) FinishedOverride
    }

    class ReadingStatusChoice {
        +FINISHED
        +UNREAD
        +AUTOMATIC
        +WANT_TO_READ
        +READING
        +PAUSED
        +DID_NOT_FINISH
        +wireName String
        +override FinishedOverride
        +fromWire(value) ReadingStatusChoice
        +forOverride(override) ReadingStatusChoice
    }

    class NarrativeCoverage {
        +FULL
        +PARTIAL
        +wireName String
        +fromWire(value) NarrativeCoverage
    }

    class ResumeCandidate {
        +String identity
        +String fileUrl
        +Double totalProgression
        +Boolean finished
        +Boolean partialCoverage
        +FinishedOverride override
    }

    class ReadingState {
        +Double progression
        +ReadingStatus status
        +Long updatedAt
    }

    class ReadingBaseline {
        +Double progression
        +ReadingStatus status
    }

    ReadingStatusChoice --> FinishedOverride : "maps to"
    FinishedOverride <.. ReadingStatusChoice : "mapped from via forOverride"
    ReadingStatus ..> NarrativeCoverage : "gated by partialCoverage"
    ResumeCandidate --> FinishedOverride : "carries"
    ResumeCandidate --> ReadingStatus : "resolved to"
    ReadingState --> ReadingStatus : "stores"
    ReadingBaseline --> ReadingStatus : "stores"
```

**Diagram sources**
- [ReadingStateMerge.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L175)
- [ResumeDecision.kt:1-46](file://app/src/main/kotlin/com/chmouel/liseur/domain/ResumeDecision.kt#L1-L46)

### Historical Reasoning: ADR-0072 and ADR-0059

**ADR-0072 — Reading status choices** documents why the explicit-choice model exists. Its context section states the core problem directly: "A position does not say whether a reader intends to begin, has paused, or has stopped reading a book." The decision exposes automatic, unread, want-to-read, reading, paused, did-not-finish, and finished choices, with an explicit choice winning over the position until changed and `Automatic` withdrawing the choice. Its consequences include peer degradation ("peers that cannot represent a choice receive their closest supported status or position") and graceful downgrade for old backups ("older backups without a choice leave the existing choice unchanged").

**ADR-0059 — Forget the furthest position** addresses a related but distinct failure mode. The manual sync dialog had shown the furthest position ever recorded for a book; an accidental jump to, say, 98% stayed there forever because peaks are never reset by rereading or marking unread, and the server rebuilds the peak from an append-only ops log on every snapshot. ADR-0059 adds an online-only `POST /v1/works/{id}/furthest/forget` that raises a per-work floor and starts peak tracking over from the current place. Crucially, the forget operation does not delete anything in the ops log, and a device that already caught up learns about it only through the changes page — which mirrors the broader design principle that an action's effect must propagate even when no op is appended.

The link between the two is conceptual rather than structural: ADR-0072 gives us a way to say "this book is not finished" that does not depend on the position, while ADR-0059 ensures that the *record* of the position can be retired without corrupting the story. Both exist to stop a position value from becoming the sole authority on completion status.

```mermaid
flowchart LR
    Position["Raw position<br/>(progression, partialCoverage)"] --> Decide["readingStatusFor"]
    Override["Explicit intent<br/>(FinishedOverride)"] --> Decide
    Decide --> Status["ReadingStatus<br/>(one answer)"]
    Status --> Shelf["Library shelf bucket"]
    Status --> Resume["shouldResume"]
    Status --> Sync["kabe-syc status act"]
    Status --> Export["Goodreads CSV export"]
    Style Position stroke-width:2px
    Style Override stroke-width:2px
```

[No sources needed since this diagram shows conceptual workflow, not actual code structure]

**Section sources**
- [ADR-0072](file://docs/adr/0072-reading-status-choices.md)
- [ADR-0059](file://docs/adr/0059-forget-the-furthest-position.md)

## Dependency Analysis

All consumers route through `readingStatusFor`. The dependency graph below shows the direct import relationships that bind the model to the rest of the application.

```mermaid
graph TB
    RSM["ReadingStateMerge.kt"]
    RES["ResumeDecision.kt"]
    LFI["LibraryFilters.kt"]
    FS["FinishedState.kt"]
    RP["ReadingProgress.kt"]
    BK["Book.kt"]
    SO["SyncOps.kt"]
    KSR["KoboSyncRepository.kt"]
    KOM["KomgaSyncRepository.kt"]
    KS["KosyncPositionSync.kt"]
    BO["BookOrbitStatusSync.kt"]

    RSM --> RES
    RSM --> LFI
    RSM --> FS
    RSM --> RP
    RSM --> BK
    RSM --> SO
    RSM --> KSR
    RSM --> KOM
    RSM --> KS
    RSM --> BO
```

**Diagram sources**
- [ReadingStateMerge.kt:1-175](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L1-L175)

Every one of the listed files imports either `FinishedOverride`, `ReadingStatus`, `NarrativeCoverage`, or `readingStatusFor`. Notable wiring patterns:

- `Book.readingStatus` resolves the stored `FinishedOverride` with `FinishedOverride.fromStored` and the coverage with `NarrativeCoverage.fromWire`, then forwards to `readingStatusFor`.
- `ReadingProgress` performs the same dual parse in multiple places, including within the progress update path where it combines the new progression with `previous?.override ?: FinishedOverride.NONE`.
- `SyncOps` serializes `NarrativeCoverage` as a JSON field named `coverage`, which is what arrives on the wire.
- `FinishedState.writeStatus` is the authoritative writer: it recomputes `status` from `readingStatusFor` before persisting, keeping the derived flag in lockstep with the override.
- `resumeDecision.shouldResume` is the only consumer that needs the shared threshold exposed publicly, because it compares against `FINISHED_PROGRESSION` directly.

**Section sources**
- [Book.kt:370-385](file://app/src/main/kotlin/com/chmouel/liseur/data/db/Book.kt#L370-L385)
- [ReadingProgress.kt:150-160](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingProgress.kt#L150-L160)
- [SyncOps.kt:20-35](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/SyncOps.kt#L20-L35)
- [FinishedState.kt:145-160](file://app/src/main/kotlin/com/chmouel/liseur/data/library/FinishedState.kt#L145-L160)

## Performance Considerations

The decision function is a pure, constant-time cascade of comparisons over primitives. There is no I/O, no allocation beyond the returned enum instance, and no recursion. The relevant characteristics are:

- **O(1)** per call. Each branch is a single numeric or enum comparison.
- **No allocations** beyond the returned `ReadingStatus` reference, which is an enum singleton.
- **Branch predictability**: the most common path (`override == NONE` followed by a progression comparison) is stable across a session because the override column rarely changes mid-use.
- **The shared threshold avoids duplicated logic.** Because `shouldResume` routes through `readingStatusFor` instead of comparing its own copy of `0.97`, the two questions that must stay synchronized can never drift — adding another conditional here is the only way to break the invariant.
- **The `finalChecked` guard is evaluated once per decision**, so partial coverage never short-circuits more than once even when called repeatedly.

Calls accumulate across the UI refresh path (`BookDetailsViewModel`, `LibraryViewModel`, `ResumeDecisionTest`-style lookups), but each invocation is cheap enough that the dominant cost in practice is database row reads, not the status resolution itself.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

Common symptoms and the underlying cause each relates to.

| Symptom | Likely Cause | Where to Look |
|---|---|---|
| A book reappears as "finished" immediately after being marked unread | `finishedAt = null` was being used as the sole finished indicator; the override now guards against this | `FinishedState.applyFlag` and `FinishedState.refreshFromProgress` |
| A half-page clip is marked finished despite stopping at `1.0` | Coverage information was not propagated, or the recording came from a source that does not set `partialCoverage` | `SyncOps` JSON parsing of `coverage`; `readingStatusFor(..., partialCoverage = true)` |
| An explicit choice disappears after restore | Old backup format had no choice field; `fromStored(null)` degrades to `NONE`, restoring `AUTOMATIC` behavior | `FinishedOverride.fromStored`, `FinishedRuleTest` |
| Library shelves disagree with the reader screen | Some path is bypassing `readingStatusFor` and using a raw threshold instead | `shelveStateFor`, `FinishedState.refreshFromProgress` |
| A remote status arrives but the position is lost | Server reported status-only; this produces `AdoptStatus` rather than `Pull` | `reconcileReadingState` status-only branch |
| Unknown wire status crashes older client | `fromWire` defaults to `READY_TO_READ`; a crash indicates unexpected parsing elsewhere | `ReadingStatus.fromWire`, `ReadingStatusChoice.fromWire` |

The `reconcileReadingState` function deserves particular attention when diagnosing sync issues. Its early-exit ordering is intentional:

1. `null, null` → `InSync` (nothing to do).
2. Only remote exists → always `Pull`.
3. Only local exists → `Push` if dirty, otherwise `InSync`.
4. Same spot (including within tolerance) → `InSync`.
5. Pending unread reset or undelivered local reset → force `Push` of local, preventing an old position from reappearing.
6. Remote status-only → adopt the status, keep local position.
7. Percentage-only partners → tolerance branches based on baseline anchors.
8. Full-path comparison with `EPSILON` and `LOCAL_MOVE_EPSILON` thresholds.

```mermaid
flowchart TD
    Start(["reconcileReadingState"]) --> BothNull{"both null?"}
    BothNull -->|"Yes"| InSync1["InSync"]
    BothNull -->|"No"| OnlyRemote{"local null?"}
    OnlyRemote -->|"Yes"| Pull["Pull(remote)"]
    OnlyRemote -->|"No"| OnlyLocal{"remote null?"}
    OnlyLocal -->|"Yes"| DirtyPush{"localDirty?"}
    DirtyPush -->|"Yes"| Push["Push(local)"]
    DirtyPush -->|"No"| InSync2["InSync"]
    OnlyLocal -->|"No"| SameSpot{"sameSpot?"}
    SameSpot -->|"Yes"| InSync3["InSync"]
    SameSpot -->|"No"| UnreadReset{"pending reset?"}
    UnreadReset -->|"Yes"| ForcePush["Push(local)"]
    UnreadReset -->|"No"| StatusOnly{"remote.progression == null?"}
    StatusOnly -->|"Yes"| Adopt["AdoptStatus or Push or InSync"]
    StatusOnly -->|"No"| PercentBranch["Percentage-only tolerance path"]
    PercentBranch --> ExactAgree{"exactPositionAgreement?"}
    ExactAgree -->|"false"| BaselinePath["baseline anchor branching"]
    ExactAgree -->|"true"| MovePath["movedFrom with EPSILON"]
```

**Diagram sources**
- [ReadingStateMerge.kt:210-300](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L210-L300)

**Section sources**
- [ReadingStateMerge.kt:210-330](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L210-L330)
- [FinishedState.kt:165-195](file://app/src/main/kotlin/com/chmouel/liseur/data/library/FinishedState.kt#L165-L195)
- [FinishedRuleTest.kt:98-113](file://app/src/test/kotlin/com/chmouel/liseur/domain/FinishedRuleTest.kt#L98-L113)

## Conclusion

The state-convergence model rests on a small number of deliberate constraints:

1. **One decision point.** `readingStatusFor(progression, override, partialCoverage)` is the only function that answers whether a book is finished. Every caller — the reader, the library shelf, calibre-web/Kobo sync, Komga, BookOrbit, lisez-sync, `FinishedState`, `Book`, `ReadingProgress`, `SyncOps`, and `ResumeDecision` — funnels through it.
2. **Intent outranks position.** `FinishedOverride.NONE` is the delegation switch; any other override short-circuits the progression logic entirely. This is what makes a hand-marked unread book survive at the last page.
3. **One shared threshold.** `FINISHED_PROGRESSION = 0.97` is declared once in `ResumeDecision.kt` and consumed by both the completion test and the resume decision, so "finished" and "not worth resuming" cannot diverge.
4. **Partial coverage is a hard gate.** Before the `FINISHED_PROGRESSION` comparison, `partialCoverage` forces `READING`. A recording that covers only part of the narrative can sit at `1.0` indefinitely without ever flipping the book.
5. **Bidirectional mapping is closed.** `ReadingStatusChoice.override` and `forOverride` form an exhaustive inverse pair over the same seven members, and `fromStored`/`fromWire` degrade unknown inputs to safe defaults.
6. **History is preserved explicitly.** `finishedAt = null` cannot distinguish "never finished" from "deliberately marked unread", which is precisely why ADR-0072 stores intent outright and why ADR-0059 allows the record of the position to be retired without conflating it with intent.

The result is a model in which a book cannot be finished in one corner of the app while being unfinished in another, and where a user's deliberate intent — finished, unread, want-to-read, reading, paused, did-not-finish, or automatic — is the single authority that the position alone can never override.

[No sources needed since this section summarizes without analyzing specific files]