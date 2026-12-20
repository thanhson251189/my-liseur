# Home Screen, Statistics & Book Details

<cite>
**Referenced Files in This Document **
- [ReadingStatsViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt)
- [ReadingStatsScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsScreen.kt)
- [BookReadingStatsScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/BookReadingStatsScreen.kt)
- [ReadingDuration.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingDuration.kt)
- [ReadingHeatmap.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingHeatmap.kt)
- [StatsComponents.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/StatsComponents.kt)
- [StatsSnapshotUnion.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/StatsSnapshotUnion.kt)
- [StatsRange.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsRange.kt)
- [StatsChart.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsChart.kt)
- [StatsUnion.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsUnion.kt)
- [ReadingStats.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt)
- [ReadingSessionClock.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingSessionClock.kt)
- [PersonalEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt)
- [HomeQuotes.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt)
- [QuoteDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt)
- [RemoteStatsRefresh.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/RemoteStatsRefresh.kt)
- [LiseurSyncEvaluations.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncEvaluations.kt)
- [BookDetailsScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsScreen.kt)
- [BookEvaluation.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt)
- [LibraryFilters.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt)
- [0018-period-over-period-reading-comparison.md](file://docs/adr/0018-period-over-period-reading-comparison.md)
- [0021-cross-device-reading-statistics.md](file://docs/adr/0021-cross-device-reading-statistics.md)
- [0024-cross-device-reading-comparison.md](file://docs/adr/0024-cross-device-reading-comparison.md)
- [0030-account-timezone-for-local-stats.md](file://docs/adr/0030-account-timezone-for-local-stats.md)
- [0060-server-stats-when-liseur-sync-is-set-up.md](file://docs/adr/0060-server-stats-when-liseur-sync-is-set-up.md)
- [0065-marking-a-book-unread.md](file://docs/adr/0065-marking-a-book-unread.md)
- [0071-home-quotes-come-from-what-was-read.md](file://docs/adr/0071-home-quotes-come-from-what-was-read.md)
- [0072-reading-status-choices.md](file://docs/adr/0072-reading-status-choices.md)
- [0073-private-ratings-and-reviews.md](file://docs/adr/0073-private-ratings-and-reviews.md)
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
This document describes the home screen reading quote feature, the statistics dashboard, and the per-book details presentation. It explains how local sessions are converted into aggregate and per-book statistics, how a still-running sitting is counted, how imported reading history preserves its original time, how liseur-sync produces and merges remote aggregates, how period-over-period comparisons are formed, which reading status choices exist and how marking a book unread works, how personal ratings and reviews are stored through `PersonalEvaluation.kt`, where home quotes come from, and how the book detail sheet exposes that information. It also provides example queries against the stats aggregates and shows how UI state binds those values, with notes on rendering performance and consistency after sync reconciliation.

## Project Structure
The relevant implementation lives across the domain layer, the statistics UI layer, the quote subsystem, the liseur-sync integration, and the book details screen:

```mermaid
graph TB
    DomainStats["Domain stats types<br/>ReadingStats<br/>ReadingDay<br/>BookReadingStats"]
    RangeCompare["Period model<br/>StatsRange<br/>comparison()"]
    Clock["Session clock<br/>ReadingSessionClock"]
    ViewModel["Statistics view model<br/>ReadingStatsViewModel"]
    Screen["Statistics screens<br/>ReadingStatsScreen<br/>BookReadingStatsScreen"]
    Charts["Chart helpers<br/>StatsChart<br/>ReadingDuration<br/>ReadingHeatmap"]
    Quotes["Home quotes pipeline<br/>HomeQuotes<br/>QuoteDatabase"]
    LiseurSync["Remote snapshot refresh<br/>RemoteStatsRefresh"]
    SyncEval["Evaluation sync<br/>LiseurSyncEvaluations"]
    Details["Book details page<br/>BookDetailsScreen"]
    EvaluationDb["Per-book evaluation storage<br/>BookEvaluation"]
    Filters["Shelf and unread decision<br/>shelfStateFor"]

    DomainStats --> ViewModel
    RangeCompare --> ViewModel
    Clock --> DomainStats
    ViewModel --> Screen
    ViewModel --> Charts
    Screen --> ViewModel
    Quotes --> Screen
    LiseurSync --> ViewModel
    SyncEval --> Details
    EvaluationDb --> Details
    Filters --> Details
    ViewModel --> QuoteDb["Quote database"]
```

**Diagram sources**
- [ReadingStatsViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1-L200)
- [ReadingStats.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L1-L200)
- [StatsRange.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsRange.kt#L1-L200)
- [ReadingSessionClock.kt:1-87](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingSessionClock.kt#L1-L87)
- [ReadingStatsScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsScreen.kt)
- [BookReadingStatsScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/BookReadingStatsScreen.kt)
- [StatsChart.kt:1-56](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsChart.kt#L1-L56)
- [ReadingDuration.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingDuration.kt)
- [ReadingHeatmap.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingHeatmap.kt)
- [HomeQuotes.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L1-L200)
- [QuoteDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt)
- [RemoteStatsRefresh.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/RemoteStatsRefresh.kt#L1-L50)
- [LiseurSyncEvaluations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncEvaluations.kt#L1-L200)
- [BookDetailsScreen.kt:1-250](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsScreen.kt#L1-L250)
- [BookEvaluation.kt:1-176](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt#L1-L176)
- [LibraryFilters.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt)

**Section sources**
- [ReadingStatsViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1-L200)
- [ReadingStats.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L1-L200)
- [ReadingSessionClock.kt:1-87](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingSessionClock.kt#L1-L87)
- [StatsRange.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsRange.kt#L1-L200)
- [StatsChart.kt:1-56](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsChart.kt#L1-L56)
- [HomeQuotes.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L1-L200)
- [BookEvaluation.kt:1-176](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt#L1-L176)

## Core Components
- **Reading session clock**: Converts foreground, monotonic timestamps into committed reading time without relying on wall-clock order. It starts on resume, checkpoints on persistence points, stops on pause, and never credits negative elapsed time.
- **Domain aggregate types**: `ReadingStats` carries totals, recent days, per-book rows, sessions, streaks, and per-day breakdowns. `BookReadingStats` adds progress, pending counts, first read date, and work identity for books known only to the server.
- **Range and comparison**: `StatsRange` encodes calendar-aligned spans plus their matching elapsed portion of the previous week, month, or year. `StatsRange.comparison()` returns `ComparisonSpans`, which own current and previous date spans and the day-bound cutoff used for proration.
- **Statistics view model**: Collects sessions, applies `readingStats()`, computes chart series, derives headline totals, provenance, weekly goal progress, consistency days, and optional cross-device merge. It owns `ReadingStatsUiState`, including `Loading`, `Unavailable`, and `Ready`.
- **Statistics screens**: Bind `Ready.stats`, `headlines`, range selection, charts, heatmap, and book rows. Per-book details expose total minutes, recent days, and pace.
- **Home quotes**: Publish one quote from a previously reached book, preferring already-read highlights; otherwise walk content up to the reader's ceiling and score candidate lines locally.
- **Personal evaluations**: Persist one rating and one review per book row without a cascading foreign key, with validation in `PersonalEvaluation`.
- **Book details**: Present status, action buttons, metadata, file info, evaluation edits, and AI companion sections. Unread classification flows through `shelfStateFor`.
- **Liseur-sync helpers**: `RemoteStatsRefresh` maintains offline widget cache snapshots; evaluations synchronization resolves retained identities and posts edits across all copies.

**Section sources**
- [ReadingSessionClock.kt:1-87](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingSessionClock.kt#L1-L87)
- [ReadingStats.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L1-L200)
- [StatsRange.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsRange.kt#L1-L200)
- [ReadingStatsViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1-L200)
- [HomeQuotes.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L1-L200)
- [PersonalEvaluation.kt:1-13](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt#L1-L13)
- [BookDetailsScreen.kt:1-250](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsScreen.kt#L1-L250)
- [RemoteStatsRefresh.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/RemoteStatsRefresh.kt#L1-L50)
- [LiseurSyncEvaluations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncEvaluations.kt#L1-L200)

## Architecture Overview
The statistics flow moves raw monitoring data through a pure session clock into Room-backed session rows, then into domain aggregates, then into Compose UI state. When liseur-sync is configured, a supported snapshot can replace device-local figures with an exact union plus overlap evidence. Comparisons either follow the client-local rule or are supplied by the same snapshot when the capability exists.

```mermaid
sequenceDiagram
    participant Reader as "Reader activity"
    participant Clock as "ReadingSessionClock"
    participant Sessions as "Session DAO"
    participant VM as "ReadingStatsViewModel"
    participant Snap as "LiseurSyncSnapshots"
    participant Stats as "Stats aggregates"
    participant Chart as "Chart reducers"
    participant UI as "ReadingStatsScreen"

    Reader->>Clock: resume / checkpoint / pause
    Clock-->>Reader: committed milliseconds
    Reader->>Sessions: persist session rows
    UI->>VM: select StatsRange
    VM->>Sessions: query sessions for window
    VM->>Stats: readingStats(), readingTotals()
    Stats-->>VM: ReadingStats
    VM->>Snap: request snapshot when account allows
    Snap-->>VM: CompleteStatsSnapshot (totals + overlap)
    VM->>Stats: unify snapshot and captured local
    VM->>Chart: readingPeriods()
    Chart-->>VM: ReadingPeriod list
    VM-->>UI: ReadingStatsUiState.Ready
    UI->>UI: bind headline, ranges, charts, book rows
```

**Diagram sources**
- [ReadingSessionClock.kt:1-87](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingSessionClock.kt#L1-L87)
- [ReadingStatsViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1-L200)
- [ReadingStats.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L1-L200)
- [StatsChart.kt:1-56](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsChart.kt#L1-L56)

## Detailed Component Analysis

### Aggregate and per-book statistics
Local statistics are rebuilt from session rows rather than maintained incrementally. The most important building blocks are:

- **`BookReadingStats`**: holds per-book total milliseconds, local pending milliseconds, last and first read moments, progression, finished flag, session count, pending sessions, covers, and optionally a server `workId`. Its `isLocal` flag decides whether the row can be opened.
- **`ReadingDay`**: daily totals with pending subtotals so the chart and the list always describe the same span.
- **`ReadingStats`**: combines `totalMs`, `pendingMs`, `booksRead`, `booksFinished`, `recent`, `sessions`, `streakDays`, `progressionPerHour`, and a day-keyed map of `BookReadingStats`. It exposes `isEmpty`, `booksIn(from, to)`, and `Empty`.

Aggregation respects session grouping gaps, counts sessions per day, keeps only active reading time in totals, and reports the longest session separately. Per-day books are sorted by total seconds, while `booksIn` groups multi-row results by stable key and sums totals and pending values.

```mermaid
flowchart TD
    Start(["Start from session rows"]) --> GroupByDay["Assign each session to its ending day"]
    GroupByDay --> SumDay["Sum active milliseconds per day"]
    SumDay --> BuildBooks["Group by book and compute totals, sessions,<br/>first read, last read, progression"]
    BuildBooks --> CountMeta["Count books read and finished"]
    CountMeta --> Recent["Build recent ReadingDay list"]
    Recent --> DayMap["Aggregate per-day BookReadingStats map"]
    DayMap --> Streak["Compute consecutive positive-activity days"]
    Streak --> Pace["Derive progressionPerHour if duration permits"]
    Pace --> Result(["Return ReadingStats"])
```

**Diagram sources**
- [ReadingStats.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseau/domain/ReadingStats.kt#L1-L200)

#### Session clock behavior
`ReadingSessionClock` is intentionally independent of persistence:

| Action | Effect |
|---|---|
| `resume(atMillis)` | Starts fresh accounting idempotently |
| `checkpoint(atMillis)` | Records safe persisted moment and returns current total |
| `pause(atMillis)` | Finalizes and returns final milliseconds |
| Backward monotonic input | Never subtracts time |
| Paused start | Returns zero instead of paying for a dialog or early lifecycle event |

Because timestamps are monotonic and credited only when they move forward, correcting the device clock cannot add or remove reading time. There is no built-in inactivity cap; long study sessions stay attributed to reading unless the application introduces its own policy.

**Section sources**
- [ReadingSessionClock.kt:1-87](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingSessionClock.kt#L1-L87)
- [ReadingStats.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L1-L200)

#### Imported sitting handling
Imported readings preserve the time they actually happened rather than being stamped with import time:

- `updated_at` remains the device write time and participates in derived op identifiers.
- `read_at` records the originating wall-clock moment for display ordering.
- Import backfill uses `synced_at = updated_at` to recognize pulled rows and copy the remote time there.
- Remote times are clamped to now, avoiding fast clocks pinning a book to the top of shelves indefinitely.
- A row without a progression or locator reports no reading.

Name resolution is rationed by work cost and ordered by the newer of `read_at` and `last_opened_at`. Partial runs keep working items owed and report incomplete outcomes without retry loops taking over WorkManager.

**Section sources**
- [0032-imported-reading-keeps-its-own-time.md](file://docs/adr/0032-imported-reading-keeps-its-own-time.md)

#### Period-over-period comparison
A `ComparisonSpans` value represents the selected calendar span and its previous-era counterpart:

- Week comparison uses exactly seven days on both sides.
- Month comparison clamps the earlier month's last day when the day-of-month does not exist.
- Year comparison lets the calendar library clamp leap day differences.
- Both periods stop at the same wall-clock time of day found in the selected timezone. That second bound avoids every afternoon counting as “less” merely because the baseline includes later hours.
- Only completed spans return a comparison; `ALL_TIME` has no meaningful predecessor.
- Percentage computation is symmetric: difference divided by the previous period, rounded to a whole percent. Zero baselines do not invent ratios; equal rounded values read as the same.
- A successful lisezr-sync snapshot supplies the comparison in its own timezone. Without capability, the client falls back to local computation and keeps the “this device” label.

**Section sources**
- [StatsRange.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsRange.kt#L1-L200)
- [0018-period-over-period-reading-comparison.md](file://docs/adr/0018-period-over-period-reading-comparison.md)
- [0024-cross-device-reading-comparison.md](file://docs/adr/0024-cross-device-reading-comparison.md)

#### Remote statistics and union aggregation
When the lisezr-sync token can read insights:

1. `ReadingStatsViewModel` treats the connected account as a source capable of providing `THIS_DEVICE` versus `ALL_DEVICES`.
2. The view model tags replies by the span asked about, cancels superseded requests, and refuses answers mismatching the saved context.
3. An exact proof requires `server + captured local - actual server overlap`, where overlap uses what the server itself counted.
4. Validation rejects nonfinite, negative, oversized, or inconsistent inputs.
5. If exact proof fails — missing chunks, malformed numbers, legacy evidence, unknown peer alias, changed account zone, or unsupported server history — the dashboard shows this device’s figures with appropriate labeling.
6. Account timezones govern exact merging; local-only computation follows the device zone. Comparison stays consistent by following the snapshot when present and remaining purely local otherwise.

```mermaid
flowchart TD
    Fetch(["Fetch snapshot for selected StatsRange"]) --> Validate{"Proof valid?"}
    Validate -->|Yes| Union["server + local - actual overlap"]
    Union --> CompareHeadline["Use snapshot comparison or none"]
    CompareHeadline --> Ready(["Show ALL_DEVICES result"])
    Validate -->|No| LocalOnly["Fall back to THIS_DEVICE aggregates"]
    LocalOnly --> Label(["Label provenance and omit unproven comparison"])
```

**Diagram sources**
- [ReadingStatsViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1-L200)
- [StatsUnion.kt:1-57](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsUnion.kt#L1-L57)
- [RemoteStatsRefresh.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/RemoteStatsRefresh.kt#L1-L50)
- [0021-cross-device-reading-statistics.md](file://docs/adr/0021-cross-device-reading-statistics.md)
- [0060-server-stats-when-liseur-sync-is-set-up.md](file://docs/adr/0060-server-stats-when-liseur-sync-is-set-up.md)

#### UI binding of stats values
`ReadingStatsUiState.Ready` is the single observable result consumed by the statistics screens:

| Property | UI role |
|---|---|
| `stats.totalMs` | Headline reading time |
| `stats.pendingMs` | Shows unsent reading alongside the headline |
| `stats.sessions` and `pendingSessions` | Session counts |
| `stats.streakDays` | Consecutive activity streak |
| `stats.progressionPerHour` | Pace tile; flagged as server-only when needed |
| `stats.books` | Per-book rows with totals, first/last read, progression, finish flag |
| `stats.recent` | Heatmap and consistency days |
| `range.startDate(...)` | X-axis labels for charts |
| `weeklyGoalMinutes` | Progress toward the weekly target |
| `consistencyDays` | Compact heatmap beyond the selected span |
| `provenance` | States “this device” or “all devices” |

`Ready.snapshotId` identifies the live snapshot that produced the figures. Range changes, account changes, session invalidation, and new snapshots are combined into one state stream.

**Section sources**
- [ReadingStatsViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1-L200)
- [ReadingStatsScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsScreen.kt)
- [BookReadingStatsScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/BookReadingStatsScreen.kt)

### Example queries against stats aggregates
These examples describe representative Room-style queries rather than literal method calls. They correspond to tables and projections behind the session DAO and reading progress DAO.

| Query type | Purpose | Expected result |
|---|---|---|
| Select active days in a range | Find dates with positive reading time for the activity chart | `(date, totalMs)` ordered ascending |
| Sum per-day totals | Feed `ReadingPeriod` bucketing | One row per chosen day, week, month, or year |
| Filter by book URL | Compute per-book metrics in the selected span | `(bookUrl, title, author, totalMs, sessions, firstReadAt, lastReadAt, progression, finished)` |
| Distinct finished rows | Derive `booksFinished` | Set of finished book keys |
| Distinct started rows | Derive `booksRead` | Set of books with any tracked reading |
| Combine snapshot buckets | Add `server + captured local - overlap` | Consistent totals per day and per book |
| Recent N days | Supply heatmap input | Up to 28 trailing days |
| Session counts | Report number of sittings | Counts less than the gap threshold |
| First and last read timestamps | Support “started when” and recency sorting | Null-first or null-last depending on query intent |

Charts consume these aggregates through `StatsChart.readingPeriods`, which converts daily buckets into the calendar unit belonging to the selected `StatsRange`. The heat map uses `consistencyDays`, while `ReadingDuration` renders durations in locale-aware units without recomputing totals.

**Section sources**
- [StatsChart.kt:1-56](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsChart.kt#L1-L56)
- [ReadingStatsViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1-L200)
- [ReadingDuration.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingDuration.kt)
- [ReadingHeatmap.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingHeatmap.kt)

### Reading status choices and mark-unread
Status acts carry intent separate from position. The supported choices are automatic, unread, want to read, reading, paused, did not finish, and finished. An explicit choice wins until replaced; automatic mode withdraws it when the reader makes another clear act. Other choices do not reset the locator. Mark-unread resets the locator and percentage and advances position and status revisions.

`s shelstateFor` is the single authority:

| Condition | Status result |
|---|---|
| Explicitly marked finished | Finished |
| Explicitly marked unread | Unread |
| Progress past `startedAfter` | In progress |
| Everything else | Unread |

Mark-unread writes after earlier position events in `ReadingPositionPublisher`, keeps an `unread_reset_revision` owed to peers, suppresses restoring older remote places, opens at the beginning, and clears on the next local movement except for specific cases such as backups, reflows, or read-aloud checkpoints.

```mermaid
stateDiagram-v2
    [*] --> Automatic
    Automatic --> Unread : "mark unread"
    Automatic --> WantToRead : "want to read"
    Automatic --> Reading : "open and turn pages"
    Automatic --> Paused : "pause explicitly"
    Automatic --> DidNotFinish : "did not finish"
    Automatic --> Finished : "mark finished"
    Unread --> Reading : "continue reading"
    Unread --> Finished : "finish"
    Unread --> Paused : "explicit pause"
    WantToRead --> Reading : "begin reading"
    WantToRead --> Unread : "change decision"
    Reading --> Paused : "stop temporarily"
    Reading --> Finished : "finish"
    Paused --> Reading : "resume"
    Paused --> DidNotFinish : "abandon"
    DidNotFinish --> Reading : "return"
    DidNotFinish --> Unread : "mark unread"
    Finished --> Unread : "mark unread again"
```

**Diagram sources**
- [0072-reading-status-choices.md](file://docs/adr/0072-reading-status-choices.md)
- [0065-marking-a-book-unread.md](file://docs/adr/0065-marking-a-book-unread.md)
- [LibraryFilters.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt)

**Section sources**
- [0072-reading-status-choices.md](file://docs/adr/0072-reading-status-choices.md)
- [0065-marking-a-book-unread.md](file://docs/adr/0065-marking-a-book-unread.md)

### Personal ratings and reviews
`PersonalEvaluation.kt` declares field names and validation:

| Field | Wire value range | Rule |
|---|---|---|
| `rating` | Integer `2`–`10`, meaning half-star steps | Stored as integer string or removed |
| `review` | UTF-8, nonblank, no NUL | Maximum 8192 bytes |

The `valid()` function validates both before insertion. Storage lives beside books without cascading a foreign key, so evaluations survive even when the underlying file disappears. `BookEvaluation` tracks per-field value, title, author, global revision, retired revision, and update time. Per-peer `evaluation_sync` records the resolved work identity, acknowledgement revision, and sent payload. Retained evaluations bridge a renamed or moved book URL to its surviving identity.

Editing is transactional:

1. Reject unchanged edits early.
2. Invalidate applied server fields.
3. Insert a new `BookEvaluation` row with `nextRevision()`.
4. Preserve `retiredRevision` for old rows.
5. Synchronize in version order across all known copies.
6. Retire older local edits once a newer accepted revision arrives elsewhere.
7. On export, write JSON with `format: "liseur-evaluations"` and `version: 1`, including `book_url`, `title`, `author`, and whichever fields have values.

**Section sources**
- [PersonalEvaluation.kt:1-13](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt#L1-L13)
- [BookEvaluation.kt:1-176](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt#L1-L176)
- [LiseurSyncEvaluations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncEvaluations.kt#L1-L200)
- [0073-private-ratings-and-reviews.md](file://docs/adr/0073-private-ratings-and-reviews.md)

### Home quotes
Home quotes must never reveal unreached content:

- Prefer a highlight or annotation that ends at or before the book's ceiling.
- Otherwise walk the Readium content iterator up to the furthest reached place; a fully finished book uses its whole length.
- Score candidates with local heuristics: hard length and capitalization limits, line-level prominence, chapter proximity, general present-tense wording, turns and repeated words, and rarity weighted against the rest of the book.
- Keep 30 best lines per book in `quotes.db` along with walked depth, scorer version, and source `work_id`.
- Rerun only after a 2% move or scorer upgrade; skip walking a book that still has unreadable highlights past the ceiling.
- Choose by day seeded with a DataStore nonce so the card is stable through restarts. Another button advances to the next candidate.
- Tap opens the passage as a look without moving the reader's own place.

```mermaid
flowchart TD
    Trigger["Home needs today's quote"] --> CheckHighlights["Find highlights or notes below the read ceiling"]
    CheckHighlights --> FoundHighlight{"Found eligible highlight?"}
    FoundHighlight -->|Yes| PickHighlight["Pick highest-scoring eligible highlight"]
    FoundHighlight -->|No| ScanContent["Walk Readium content up to the ceiling"]
    ScanContent --> Score["Score sentences and chapters with MemorableLines rules"]
    Score --> Cache["Cache up to 30 lines with walker version and depth"]
    Cache --> Seed["Seed pick with daily nonce and stored quote"]
    Seed --> Return(["Return HomeQuote"])
```

**Diagram sources**
- [HomeQuotes.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L1-L200)
- [QuoteDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/QuoteDatabase.kt)
- [0071-home-quotes-come-from-what-was-read.md](file://docs/adr/0071-home-quotes-come-from-what-was-read.md)

**Section sources**
- [0071-home-quotes-come-from-what-was-read.md](file://docs/adr/0071-home-quotes-come-from-what-was-read.md)

### Book detail sheet
`BookDetailsScreen` presents the book first, followed by readable secondary material and a folded file section. Its status area reflects `shelfStateFor`, reads total reading time, offers status actions, and links to per-book statistics instead of duplicating charts. Evaluation editing is integrated:

- Title and author travel with the evaluation row so exports remain meaningful after file removal.
- Series picker and initial edit states are kept while surrounding editors are dropped from composition.
- Cover viewing hides accessibility nodes around the cover viewer but leaves the rest of the details accessible.
- An extra section can be supplied for features such as the Hardcover reading tracker.

```mermaid
flowchart TD
    Open(["Open BookDetailsScreen"]) --> Load(["Load metadata, progress, and evaluations"])
    Load --> Classify{"Classify shelf state"}
    Classify --> Actions["Render Read / Continue / Download"]
    Classify --> Status["Render reading status and time left"]
    Status --> StatusMenu["Offer status choices"]
    Status --> MarkUnread{"Mark unread?"}
    MarkUnread -->|Yes| Reset["Reset locator and percentage<br/>advance position and status revisions"]
    MarkUnread -->|No| ShowProgress["Show current progression"]
    Reset --> Details["Show book details, publications, file info"]
    ShowProgress --> Details
    Details --> Eval["Show rating and review editor"]
    Eval --> Publish["Validate and store per PersonalEvaluation"]
```

**Diagram sources**
- [BookDetailsScreen.kt:1-250](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsScreen.kt#L1-L250)
- [LibraryFilters.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/LibraryFilters.kt)
- [PersonalEvaluation.kt:1-13](file://app/src/main/kotlin/com/chmouel/liseur/domain/PersonalEvaluation.kt#L1-L13)
- [0065-marking-a-book-unread.md](file://docs/adr/0065-marking-a-book-unread.md)

**Section sources**
- [BookDetailsScreen.kt:1-250](file://app/src/main/kotlin/com/chmouel/liseur/ui/library/BookDetailsScreen.kt#L1-L250)
- [0016-book-details.md](file://docs/adr/0016-book-details.md)
- [0065-marking-a-book-unread.md](file://docs/adr/0065-marking-a-book-unread.md)

## Dependency Analysis
The statistics subsystem depends on monotonic timing, immutable span semantics, validated evaluations, and a snapshot-or-fallback merge strategy.

```mermaid
graph LR
    Clock["ReadingSessionClock"] --> Rows["Session rows"]
    Rows --> Agg["readingStats()"]
    Agg --> State["ReadingStats"]
    State --> VM["ReadingStatsViewModel"]
    Range["StatsRange.comparison()"] --> VM
    Chart["readingPeriods()"] --> VM
    Snap["LiseurSyncSnapshots"] --> VM
    Union["StatsUnion"] --> VM
    Quotes["HomeQuotes"] --> StatsUI["ReadingStatsScreen"]
    Eval["BookEvaluation"] --> Details["BookDetailsScreen"]
    SyncEval["LiseurSyncEvaluations"] --> Eval
    Remote["RemoteStatsRefresh"] --> Snapshot["Offline cache snapshot"]
    Snapshot --> VM
```

**Diagram sources**
- [ReadingSessionClock.kt:1-87](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingSessionClock.kt#L1-L87)
- [ReadingStats.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L1-L200)
- [StatsRange.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsRange.kt#L1-L200)
- [StatsChart.kt:1-56](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsChart.kt#L1-L56)
- [StatsUnion.kt:1-57](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsUnion.kt#L1-L57)
- [ReadingStatsViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1-L200)
- [HomeQuotes.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/quotes/HomeQuotes.kt#L1-L200)
- [BookEvaluation.kt:1-176](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt#L1-L176)
- [LiseurSyncEvaluations.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/LiseurSyncEvaluations.kt#L1-L200)
- [RemoteStatsRefresh.kt:1-50](file://app/src/main/kotlin/com/chmouel/liseur/data/liseursync/RemoteStatsRefresh.kt#L1-L50)

## Performance Considerations
- **Rebuild rather than mutate**: `ReadingStatsViewModel` recomputes `ReadingStats` from session rows. This removes incremental-drift bugs and keeps total, books, and charts aligned, at the cost of full reduction on refresh.
- **Chart size control**: `readingPeriods` buckets into day/week/month/year according to `StatsRange.chartPeriod`. Long histories become one bar per chosen unit instead of one bar per session.
- **Heatmap limit**: `consistencyDays` caps background at roughly 28 trailing days, keeping chart layout predictable regardless of total history length.
- **Pending tracking**: Pending milliseconds and pending sessions are carried alongside totals, so charts and headline values represent what has been told and what has not.
- **Snapshot caching**: `RemoteStatsRefresh` protects its work with a mutex, reuses the latest snapshot context, and saves only windows whose zone, peer, and date still match. A refresh for the same span retains current results on failure.
- **Quote scanning cost**: Quote walks run on an IO dispatcher, one book at a time, prioritizing recently opened books. Caching stores 30 lines per book with a scorer version; changes force regeneration without blocking Home.
- **Large session lists**: Because aggregation projects daily and book groups, it should avoid selecting unrelated columns. Indexes by book URL, started timestamp, and session end date help range scans and recent windows.
- **Account-timezone seam**: When a snapshot lands or lapses, the day boundary may shift between device and account zones. Labels and comparisons stay consistent internally, but streaks may change a day around midnight. ADR-0030 documents the seam without mandating a default.

[No sources needed since this section synthesizes guidance from referenced files rather than analyzing one new location]

## Troubleshooting Guide
| Symptom | Likely cause | Resolution path |
|---|---|---|
| Dashboard jumps between local and merged numbers | Superseded snapshot arrived after state was captured | Verify view-model generation guard and snapshot ID equality; rely on `Unavailable` when first reply is delayed |
| Merged totals are smaller than expected | Exact proof failed because legacy, malformed, or partial evidence exists | Restore overlap evidence, reconnect the correct account, or fall back to `THIS_DEVICE` with provenance labeled |
| Comparison shows “this device” unexpectedly | Server returned a mismatching span, bad cutoff, or omitted comparison block | Ask for the same `StatsRange` again; check endpoint support; prefer complete snapshot before enabling comparison |
| Imported shelf order stays stale | `read_at` was not yet applied or remote time is clamped | Pull again so `synced_at` becomes true; verify remote clocks are not far ahead of local time |
| Marking a book unread still shows Continue Reading | Unread reset revision has not been acknowledged | Wait for peer acknowledgement; ensure `unread_reset_revision` clears on resumed local movement |
| Rating saved locally but not visible remotely | Resolved work identity differs or older accepted revision beats the retry | Re-resolve aliases, confirm `acked_revision`, and let evaluation sync send edits in revision order |
| Quote is blank after resetting a book to page one | Highlight or scanned sentence lies past the new read point | Move past the ceiling or let the background scanner update after the next 2% progress change |
| Statistics differ after switching device timezone without liseurzync | Device-zone vs account-zone seam around midnight | Confirm account zone is stable; remember streak can change by one day around midnight transitions |

**Section sources**
- [0060-server-stats-when-liseur-sync-is-set-up.md](file://docs/adr/0060-server-stats-when-liseur-sync-is-set-up.md)
- [0021-cross-device-reading-statistics.md](file://docs/adr/0021-cross-device-reading-statistics.md)
- [0032-imported-reading-keeps-its-own-time.md](file://docs/adr/0032-imported-reading-keeps-its-own-time.md)
- [0065-marking-a-book-unread.md](file://docs/adr/0065-marking-a-book-unread.md)
- [0030-account-timezone-for-local-stats.md](file://docs/adr/0030-account-timezone-for-local-stats.md)
- [BookEvaluation.kt:1-176](file://app/src/main/kotlin/com/chmouel/liseur/data/db/BookEvaluation.kt#L1-L176)

## Conclusion
Home quotes, reading statistics, and book details form a coherent user story: what the reader enjoyed, how much and how consistently they read, how progress compares across periods, and how they feel about each work. The foundation is a simple session clock producing durable rows, pure aggregate functions over those rows, calendar-aligned ranges, and carefully documented fallbacks when remote information cannot be made provably exact. Marking a book unread centralizes classification, personal evaluations keep titles alongside private metadata, and the statistics UI binds a single `Ready` state so charts, totals, and book rows cannot drift apart. For large histories, chart bucketing, capped heatmaps, snapshot caching, and background quote scanning keep rendering predictable. After sync reconciliation, provenance labeling and rejection of partial evidence protect readers from trusting numbers whose origins or overlaps cannot be verified.

[No sources needed since this section summarizes findings without analyzing additional files]