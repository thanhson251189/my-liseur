# Reading Statistics

<cite>
**Referenced Files in This Document**
- [ReadingStats.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt)
- [StatsRange.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsRange.kt)
- [StatsChart.kt](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsChart.kt)
- [ReadingSession.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt)
- [SessionImportSource.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SessionImportSource.kt)
- [ReadingStatsViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt)
- [0018-period-over-period-reading-comparison.md](file://docs/adr/0018-period-over-period-reading-comparison.md)
- [0021-cross-device-reading-statistics.md](file://docs/adr/0021-cross-device-reading-statistics.md)
- [0060-server-stats-when-liseur-sync-is-set-up.md](file://docs/adr/0060-server-stats-when-liseur-sync-is-set-up.md)
- [0032-imported-reading-keeps-its-own-time.md](file://docs/adr/0032-imported-reading-keeps-its-own-time.md)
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

The reading statistics system answers a single, time-bound question: how much has this reader read, and does it feel like more or less than the same point last week? It is composed of three cooperating layers:

- **Recording layer** — `ReadingSession` and its DAO persist individual sittings (start, end, duration, progression range, idle time, upload proof). `SessionImportSource` records which archived book address each restored sitting came from so that the same import run cannot credit the same minutes twice.
- **Domain layer** — `SessionSpan`, `ReadingStats`, `ReadingDay`, `StatsBook`, `StatsRange`, `StatsChartPeriod`, `ReadingComparison`, and the pure functions `readingStats()`, `readingTotals()`, `compareReading()`, and `readingPeriods()` turn those rows into dashboard numbers and chart bars. All date math runs against the device's current `ZoneId`, which means flying changes the answer without touching stored data.
- **Integration and UI layer** — `ReadingStatsViewModel` drives the screen, asks both the local database and (when liseur-sync is configured) `RemoteStatsRefresh`/`LiseurSyncSnapshots` for aggregates, merges them via `mergeDashboard()`, and emits either a loading state, an unavailable state (ADR-0060), or a ready state with provenance declared as this device or all devices (ADR-0021).

Two architectural decisions shape everything here:

1. Imported reading keeps the time it was actually read, not the moment it arrived on disk. ADR-0032 introduced `read_at` alongside `updated_at` and clamps remote times to now, so an imported history does not leapfrog freshly read books on the shelf.
2. The period-over-period comparison is strictly local. ADR-0018 forbids mixing sources within one side of a comparison because a half-day on one device and whole days on another would report a change in habit that never happened.

When liseur-sync *is* set up, ADR-0060 changes the display rule: the server's figures are shown (plus locally pending time through the same union rules), the screen waits for the first answer instead of flashing local numbers, and any refusal becomes an error state rather than silent degradation.

## Project Structure

```mermaid
graph TB
    subgraph "Persistence"
        RS["ReadingSession<br/>reading_sessions"]
        SIS["SessionImportSource<br/>session_import_source"]
        RSDao["ReadingSessionDao"]
        SISDao["SessionImportSourceDao"]
    end

    subgraph "Domain"
        SS["SessionSpan"]
        RDS["ReadingDay"]
        SBS["StatsBook"]
        RSStat["ReadingStats / BookReadingStats"]
        SR["StatsRange"]
        SCP["StatsChartPeriod"]
        RP["ReadingPeriod"]
        RC["ReadingComparison"]
        CS["ComparisonSpans"]
    end

    subgraph "UI"
        VM["ReadingStatsViewModel"]
        UIState["ReadingStatsUiState"]
    end

    subgraph "Sync"
        LSS["LiseurSyncSnapshots"]
        RSR["RemoteStatsRefresh"]
    end

    RS --> RSDao
    SIS --> SISDao
    RSDao --> SS
    SS --> RSStat
    RSStat --> RDS
    RSStat --> RCS
    SR --> CS
    SR --> SCP
    SCP --> RP
    VM --> RSStat
    VM --> SR
    VM --> SS
    VM --> LSS
    VM --> RSR
    VM --> UISate
    RSStat --> RS
```

**Diagram sources**
- [ReadingSession.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L1-L200)
- [SessionImportSource.kt:1-53](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SessionImportSource.kt#L1-L53)
- [ReadingStats.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L1-L200)
- [StatsRange.kt:1-207](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsRange.kt#L1-L207)
- [StatsChart.kt:1-56](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsChart.kt#L1-L56)
- [ReadingStatsViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1-L200)

**Section sources**
- [ReadingSession.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L1-L200)
- [SessionImportSource.kt:1-53](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SessionImportSource.kt#L1-L53)

## Core Components

### Recording: `ReadingSession` and `SessionImportSource`

`ReadingSession` is a Room entity keyed by `book_url` (not auto-generated id), matching how positions and annotations are keyed. That is deliberate: re-fetching a calibre-web download under a new URL must keep the hours already put into it. Important fields include:

| Field | Purpose |
| --- | --- |
| `book_url` | Permanent identity; shared index with positions and annotations. |
| `started_at` / `ended_at` / `last_checkpoint_at` | Monotonic bounds; `ended_at` is only written once per session. |
| `duration_ms` | Counted from Android's monotonic clock, so correcting the device clock cannot change a total. |
| `start_progression` / `end_progression` | Fractions (not pages), because page counts depend on edition/renderer/screen size. Both null for pre-progression sittings. |
| `idle_ms` | Non-reading portion of the wall-clock interval; persisted so the uploaded row is stable even if recomputation drifts. |
| `uploadedAt` | Acknowledgement time from the sync server. |
| `importedAt` | Set when restored from a backup archive; imported sessions stay local and are never uploaded. |
| `remote_session_id` | Content-derived or peer-supplied cross-device identity, assigned once if null. |
| `originDeviceId` | Authoring device identifier for sessions pulled from another device; null for locally recorded sessions. |
| `legacyEvidenceUnknown` | Marks sessions from earlier app versions that never retained their identity. |

The DAO exposes two query families that encode the sync contract directly:

- `localSessionsForSync()` returns closed, locally recorded sessions eligible for upload, excluding both imported backups (`importedAt IS NULL`) and sessions already pulled from other devices (`origin_device_id IS NULL`). They must also carry progressions.
- `insertIgnoringConflicts(session)` plus `byRemoteSessionId()` handle idempotent writes of remotely-sourced rows, keyed on the unique `remote_session_id` index.
- `checkpoint(id, totalMs, atMillis, progression)` uses `MAX(duration_ms, :totalMs)` and `MAX(last_checkpoint_at, :atMillis)` so retrying the same checkpoint cannot pay for the same minute twice, and a stale write cannot drag a newer total backwards.
- `finish(...)` applies the same maximum logic and additionally sets `ended_at = MAX(started_at, last_checkpoint_at, :atMillis)` and derives `idle_ms` from it. Once a session is closed, a late checkpoint must not reopen the question.
- `moveBook(from, to)` re-points sessions retained under a synthetic key onto the book that now represents it.
- `assignRemoteSessionIdIfNull(id, remoteSessionId)` assigns a deterministic cross-device identity exactly once.

`SessionImportSource` exists because a sitting can be recognized under several archived addresses — the same backup restored twice, or two books merged onto one shelf entry. Keeping `archived_url` + `started_at` distinct from `reading_sessions.book_url` stops a later restore from adding the sitting again once the book resolves somewhere else. Its DAO provides `sessionIdFor(archivedUrl, startedAt)`, `record(source)` (replace-on-conflict), `reassign(fromSessionId, sessionId)` for when a deleted row's identities are handed to a replacement, and `all()` for migration/inspection.

**Section sources**
- [ReadingSession.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L1-L200)
- [SessionImportSource.kt:1-53](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SessionImportSource.kt#L1-L53)

### Domain: `ReadingStats`, `ReadingDay`, `SessionSpan`, `StatsBook`

`ReadingStats` is the aggregate the dashboard renders: totals, pending totals (never told to a server yet), books-read and books-finished counts, the per-book list, the daily series, session count, longest sitting, streak days, pace, and per-day-by-book breakdown. Its companion constant `Empty` is used when there is nothing to show but a streak still needs propagating.

`BookReadingStats` carries one book's row. Notable semantics:

- `key = bookUrl ?: "work:${workId.orEmpty()}"` gives every row a stable list key whether it is local or server-known.
- `isLocal` is true only when `bookUrl != null`, so downstream code can decide whether a cover or open action makes sense.
- `firstReadAt` is answered over *everything*, before the window is applied — "when did I start this" is a fact about the book, not the span.
- For a `bookUrl`-less row, `progression` and `finished` come from the server's own `current_progression`; null there means the server itself had nothing recent enough to say.
- `workId` is the server's name for the work and, on `bookUrl`-less rows, the row's entire identity.

`SessionSpan` is the reduced form used by every sum: `bookUrl`, `startedAt`, `durationMs`, `lastReadAt`, `uploaded`, `startProgression`, `endProgression`. The comment on `uploaded` is important: it is acknowledgement bookkeeping only, not evidence. Exact merges use transmission evidence. A sitting with no progression is never uploaded at all, so it stays pending forever — correctly, because no server can ever hold it.

`StatsBook` describes what is known about a book from everywhere except the sessions (title, author, progression, finished, covers). `SITTING_GAP_MS = 5 * 60_000L` is the pause that ends a sitting, shared with the lisez-sync counting rule.

The pure computation lives in a small set of functions:

| Function | Role |
| --- | --- |
| `readingStats(sessions, books, zone, today, range, weekStart)` | Top-level reduction; filters `durationMs > 0`, computes streak over everything, builds `booksByDay` over a union of the selected range and the 28-day consistency window, then bounds counted sessions at both `today` and `startDate`. |
| `sittings(spans, zone)` | Collapses spans into per-day sittings using `SITTING_GAP_MS`; returns `Sittings(total, pending)`. |
| `longestSittingMs(spans, zone)` | Same grouping and gap rule, tracks the largest single sitting. |
| `dailySeries(...)`, `dailyWindowSeries(...)` | Build the day-by-day series including empty days; empty days are kept deliberately — a week with two gaps is the information. |
| `streakDays(sessions, zone, today)` | Consecutive days ending today or yesterday, so a streak does not appear broken until the reader opens a book. |
| `progressionPerHour(sessions)` | Only forward movement counts; sessions lacking both progressions are excluded from both halves of the division so the local and server figures agree. |
| `readingTotals(sessions, zone, span, through)` | Bounded reduction used for the two halves of a period-over-period comparison, splitting exactly one running sitting at the cutoff. |
| `SessionSpan.day(zone)` | Assigns a sitting to a day from its `lastReadAt` in the requested zone. |
| `compareReading(period, currentMs, previousMs)` | Produces a `ReadingComparison` using double arithmetic to avoid `Long` overflow. |

**Section sources**
- [ReadingStats.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L1-L200)
- [ReadingStats.kt:200-574](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L200-L574)
- [ReadingStats.kt:574-664](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L574-L664)

### Range selection: `StatsRange`

`StatsRange` is a single enum carrying the persisted id, meaning both halves of the screen — local sums and sync server aggregates — are asked the same question in the same words. It exposes:

| Member | Meaning |
| --- | --- |
| `id` | Persisted value; never changed once released. |
| `startDate(today, weekStart)` | First day counted, or null for `ALL_TIME`. Every span here is calendar-aligned and ends today. |
| `days(today, weekStart)` | Number of days covered, counting both endpoints. |
| `chartPeriod` | The calendar unit summarizing the span in the activity chart. |
| `comparison(today, weekStart, through)` | Current span and the matching elapsed portion of the preceding period; null for `ALL_TIME`. |

Retired ids (`30d`, `90d`, `365d`) are resolved to the nearest surviving span by `fromId()` so that installed settings remain resolvable forever — someone who had asked for a year should not silently be shown this week.

`StatsChartPeriod` (`DAY`, `WEEK`, `MONTH`, `YEAR`) selects the grouping granularity for the activity chart. `ComparisonPeriod` (`WEEK`, `MONTH`, `YEAR`) names which period is being compared.

**Section sources**
- [StatsRange.kt:1-207](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsRange.kt#L1-L207)

### Chart periods: `StatsChart`

`ReadingPeriod` is one bar: a `from`/`to` pair and a `totalMs`. `readingPeriods(days, range, weekStart)` groups the supplied `ReadingDay` list into the unit that suits the range:

- `THIS_WEEK` produces exactly seven single-day bars starting at `previousOrSame(weekStart)`, padding with zeros where nothing was read.
- Wider ranges group by `day`, `week` (aligned to `weekStart`), `month` (`withDayOfMonth(1)`), or `year` (`withDayOfYear(1)`), collapsing multiple days into one `ReadingPeriod` whose sum is the period total.

The comment notes that the first and last weeks of a month are clipped to that month, keeping every bar inside the range the headline describes while still respecting the reader's local calendar week.

**Section sources**
- [StatsChart.kt:1-56](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsChart.kt#L1-L56)

### Period-over-period comparison semantics

ADR-0018 is the authoritative record. Two calendars define the semantics:

**How the two ranges are chosen.** `StatsRange.comparison()` takes the current span (which always ends today) and walks the immediately preceding calendar period:

- `THIS_WEEK`: the locale's week start through today versus the same weekdays in the preceding week — exactly seven days back on both ends, independent of which weekday the reader's calendar starts on.
- `THIS_MONTH`: first of this month through `today`'s day number versus first of the previous month through the same day number; if that day does not exist in February, the baseline ends on its last day.
- `THIS_YEAR`: 1 January through `today` versus 1 January through the same month and day; `minusYears` already clamps 29 February to 28 February.
- `ALL_TIME`: returns null — there is no previous period, and `fromId()` routing keeps retired rolling windows out of the menu entirely.

**How differences are computed.** `readingTotals(sessions, zone, span, through)` reduces the *same session snapshot* twice, in the same zone, through the same `day(zone)` rule. The only difference is the interval cut: `through` stops the count part-way through the span's last day. The cutoff is expressed as a wall-clock time, not an instant a week ago, so the clocks moving twice a year do not hand one side an hour the other never had. Where an hour is struck twice the earlier of the two is taken; where one is skipped the cutoff moves on by the length of the gap. A sitting still running at the cutoff is prorated by `(cutoff - startedAt) / (lastReadAt - startedAt)` of its measured active time; midnight divides nothing.

**Percentage formatting.** `compareReading()` divides in double space, coerces negatives to zero, clamps `abs(current - previous) / previous * 100` to `Int.MAX_VALUE`, rounds to the nearest whole percent, and returns `null` percent when the previous period is zero (a non-zero current reads "More than …", two zero periods read "Same as …"). The scope of the result is `ComparisonScope.THIS_DEVICE` from the local path and `ALL_DEVICES` when built against the server-provided comparison.

**Section sources**
- [StatsRange.kt:1-207](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsRange.kt#L1-L207)
- [ReadingStats.kt:574-664](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L574-L664)
- [0018-period-over-period-reading-comparison.md:1-200](file://docs/adr/0018-period-over-period-reading-comparison.md#L1-L200)

### Merging with `RemoteStats` and avoiding double-counting

ADR-0021 and ADR-0060 govern this. The merge formula is a strict union:

`server + captured-local − actual-server-overlap`.

All three quantities must describe one immutable set of local candidates and one coherent server snapshot. Overlap uses the duration the server *actually counted*: if an old upload stored ten wall-clock minutes for thirty measured minutes, subtract ten when adding the local thirty. Acknowledgement-only updates cannot change the result.

The `vm.mergeDashboard()` function implements the visible surface of that rule:

1. Local rows are collected keyed by `bookUrl`.
2. Server `WorkTotals.byBookUrl` entries are partitioned into `aliased` (there is a usable local book, maybe behind an older URL) and `orphaned` (an alias outliving its book). Aliased entries are collapsed onto one canonical row preferring a library entry over an old URL; orphaned entries become "elsewhere" rows.
3. For each aliased work, `totalMs = maxOf(localMs, serverMs + pendingMs)` and `sessions = maxOf(rows.sumOf { it.sessions }, insight.sessions + rows.sumOf { it.pendingSessions })`. Pending local time is added to the server figure only — taking the larger of the two sides alone would lose whichever part the other lacks.
4. `elsewhere` maps server-known works with no local file into `bookUrl = null` rows carrying the server's `title`, `author`, `activeMinutes`, `sessions`, `status`, and `currentProgression`. This is what makes the list match the total above it (ADR-0021).
5. `firstReadAt` is reconciled: the earliest local start across the work's URLs wins unless the server reports an earlier day, in which case noon in the account zone is placed next to it.
6. `recent` merges `local.recent` and `server.recent` day-by-day, filling missing days from the server and marking a day the server has not heard about yet as local-and-pending. `longestSessionMs` and `booksByDay` are dropped on a merged result — only the local side can produce them.

The ViewModel wires this together in `state`:

- `_snapshot` holds `Answered<CompleteStatsSnapshot>` tagged with the `StatsWindow.asked()` it responded to, so a month's answer cannot land on top of a week's.
- `capturedSpans = sessionSpans(snapshot.captured.sessions)` — the sessions the server answer was proved against, held immutably.
- `uniteSnapshot(inAccountZone, ...)` is called with the server totals and the captured sessions; the result is only published when `source.isCurrent(result)` and `now(result.zone).toLocalDate() == result.today`.
- When `account.serverOnly` is true, `united == null` yields `ReadingStatsUiState.Unavailable(range)` rather than showing local numbers. Otherwise the UI falls back to `local.stats` with provenance `THIS_DEVICE`.

The `mergeDashboard` helper is also exposed as a testable boundary, which is why it is `internal fun` with explicit arguments rather than a private method over internal state.

**Section sources**
- [ReadingStatsViewModel.kt:560-889](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L560-L889)
- [ReadingStatsViewModel.kt:890-1185](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L890-L1185)
- [0021-cross-device-reading-statistics.md:1-200](file://docs/adr/0021-cross-device-reading-statistics.md#L1-L200)
- [0060-server-stats-when-liseur-sync-is-set-up.md:1-53](file://docs/adr/0060-server-stats-when-liseur-sync-is-set-up.md#L1-L53)

## Architecture Overview

```mermaid
sequenceDiagram
    participant Screen as "Stats Screen"
    participant VM as "ReadingStatsViewModel"
    participant Local as "ReadingSessionDao"
    participant Snapshot as "LiseurSyncSnapshots"
    participant Remote as "RemoteStatsRefresh"
    participant DB as "Room (reading_sessions)"

    Screen->>VM: observeLiveInsights()
    VM->>VM: sample window (range, weekStart, zone, today, timeOfDay)
    loop every 60s
        VM->>VM: refreshServerInsights()
    end
    VM->>Local: observeAll()
    Local-->>VM: sessions (cold flow)
    VM->>VM: readingStats(spans, books, zone, today, range)
    VM->>VM: compareReading(currentMs, previousMs)
    alt liseur-sync configured
        VM->>Snapshot: discover()
        Snapshot->>DB: select sessions eligible for sync
        DB-->>Snapshot: captured sessions
        VM->>Snapshot: read(context, sessions, range, today, weekStart, timeOfDay, requireCurrent=false)
        Snapshot->>Snapshot: uniteSnapshot(captured + server totals)
        Snapshot-->>VM: CompleteStatsSnapshot
        VM->>VM: isCurrent(result) && today matches
        VM->>Remote: accept(publish, window.range, window.weekStart)
    end
    VM-->>Screen: ReadingStatsUiState.Loading / Unavailable / Ready
```

**Diagram sources**
- [ReadingStatsViewModel.kt:200-559](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L200-L559)
- [ReadingStatsViewModel.kt:560-889](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L560-L889)
- [ReadingSession.kt:150-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L150-L200)

## Detailed Component Analysis

### Session accumulation in `ReadingSession`

A reading stretch is recorded as one `ReadingSession`. Because `started_at` / `ended_at` come from a monotonic clock and `duration_ms` is counted from it too, a user correcting the device clock cannot retroactively change a total. `lastCheckpointAt` is the last safely persisted moment; an interrupted session closes there, not whenever the app next starts, because reopening it would invent background time.

Idle accounting is settled at close: `idle_ms = MAX(0, (MAX(started_at, last_checkpoint_at, atMillis) - started_at - MAX(duration_ms, totalMs)))`. This is stored, not recomputed, precisely because the upload derives its session id from its contents and a drifting figure would become a second session under the first one's name.

The DAO's `checkpoint(...)` and `finish(...)` both use `MAX` over `duration_ms` and `last_checkpoint_at`, making the write idempotent. `finish(...)` additionally clamps `ended_at` to `MAX(started_at, last_checkpoint_at, atMillis)` so a closed session cannot move backward.

```mermaid
flowchart TD
    Start(["Open session"]) --> Record["Record durationMs since last checkpoint<br/>Set lastCheckpointAt = now"]
    Record --> Closing{"Session closing?"}
    Closing -->|No| Wait["Wait for next tick"] --> Record
    Closing -->|Yes| Compute["Compute endedAt = MAX(startedAt,<br/>lastCheckpointAt, atMillis)<br/>Compute idleMs = wallClock - startedAt - durationMs"]
    Compute --> Persist["SET duration_ms = MAX(duration_ms, totalMs)<br/>SET last_checkpoint_at = MAX(...)<br/>SET start/end_progression = COALESCE(...)"]
    Persist --> Done(["Closed forever"])
```

**Diagram sources**
- [ReadingSession.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L120-L200)

### Imported sitting timeline handling

`SessionImportSource` decouples "the archived address a backup cited" from "the current `book_url`". Each restored sitting stores its origin in `SessionImportSource(archivedUrl, startedAt, sessionId)`, keyed by the pair. `sessionIdFor(archivedUrl, startedAt)` lets the importer detect a duplicate restoration, and `record(source)` replaces on conflict.

The import timestamp is carried on the session as `importedAt`. Three consequences follow from this field:

1. **Imported sessions are never uploaded.** `localSessionsForSync()` excludes `importedAt IS NULL`, so a backed-up history never gets resent to a newly paired server.
2. **Imported sessions are treated as acknowledged.** In `sessionSpans(...)`, `uploaded = uploadedAt != null || importedAt != null`. So imported minutes drop out of `pendingMs` and `pendingSessions`, and the day they were restored does not appear in a "still waiting for the server" chart — the session's own `startedAt` decides when it lands.
3. **Identity survives a book move.** `SessionImportSourceDao.reassign(fromSessionId, sessionId)` hands every archived identity of a row about to be deleted to the row replacing it, so a reindexed archive does not re-add minutes after the book's URL changed.

ADR-0032 is the reason this distinction matters at all. Without it, importing six months of reading in one afternoon stamped every row with the import clock, the shelf reordered on every pull, and a batch of 25 named books repeatedly leapfrogged the previous batch. The fix is to preserve the originating device's time: liseur-sync sends it as `client_ts`, Komga sends `readDate`, calibre-web sends `modified`. Import paths now take that remote time into a dedicated `read_at` column clamped to `now`, so a fast clock cannot pin a book to the top of the shelf indefinitely, while a slow clock files reading far back rather than at import time. `read_at` is a display concern only — anything that must agree across devices continues to go through revisions.

**Section sources**
- [SessionImportSource.kt:1-53](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SessionImportSource.kt#L1-L53)
- [ReadingSession.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L1-L200)
- [ReadingStatsViewModel.kt:1140-1185](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1140-L1185)
- [0032-imported-reading-keeps-its-own-time.md:1-194](file://docs/adr/0032-imported-reading-keeps-its-own-time.md#L1-L194)

### Aggregate production chain

```mermaid
flowchart LR
    Sessions["ReadingSession rows"] --> Spans["SessionSpan mapping"]
    Spans --> ReadingStats["readingStats()<br/>filter durationMs>0<br/>streak over everything<br/>window-bounded counting"]
    ReadingStats --> PerBook["booksFromSpans()<br/>sum durationMs, sessions, pendingMs<br/>group by bookUrl"]
    Spans --> Daily["dailySeries()/dailyWindowSeries()<br/>group by day(zone)"]
    Spans --> Totals["readingTotals(span, through)<br/>prorate running sitting"]
    Totals --> Comparison["compareReading(current, previous)"]
    PerBook --> Dashboard["ReadingStats"]
    Daily --> Dashboard
    Comparison --> Dashboard
    Dashboard --> Merge["mergeDashboard()<br/>server + local - overlap"]
    Merge --> UI["ReadingStatsUiState.Ready"]
```

**Diagram sources**
- [ReadingStats.kt:150-400](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L150-L400)
- [ReadingStats.kt:574-664](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L574-L664)
- [ReadingStatsViewModel.kt:560-889](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L560-L889)

Key implementation details worth calling out explicitly:

- `readingStats()` filters to `durationMs > 0` once, so a sitting that measured zero never appears anywhere. This filter is deliberately reused by `readingTotals()` for both halves of a comparison — ADR-0018 documents that a comparison whose halves disagreed about what counted would report a difference the reader did not make.
- `counted` is bounded at *both* ends. `!day.isAfter(today) && (start == null || !day.isBefore(start))`. A session dated after today (clock corrected backwards, an imported row, a flight east) would otherwise land in the total while `dailySeries` left it off the chart and `readingTotals` left it out of the comparison base.
- `breakdownStart = minOf(start, today.minusDays(27))`. `booksByDay` covers the union of the selected range and the recent 28-day consistency window so that tapping any day in either chart can show its books without building breakdowns for older history when a bounded range is selected.
- `maxOf(end, span.lastReadAt)` in `sittings()` extends a sitting forward when the next span begins within `SITTING_GAP_MS`.
- `progressionPerHour()` skips any span missing `startProgression` or `endProgression`, and skips it from both the numerator and denominator so that pre-progression sessions — which are never uploaded either way — cannot make the reader look slower over time.

### Chart point generation in `StatsChart`

`readingPeriods(days, range, weekStart, zone)` is the bridge between the domain model and the composable chart. It takes a `List<ReadingDay>` already produced by `dailySeries()` (or a server-side equivalent) and reshapes it:

- Empty input short-circuits to `emptyList()`.
- `THIS_WEEK` constructs exactly seven `ReadingPeriod`s spanning `days.first().date.with(previousOrSame(weekStart))..that.plusDays(6)`, looking each up in an `associateBy { it.date }` so unknown days contribute zero. This is the only path that ignores `range.chartPeriod` directly, because a week must always be seven bars.
- Everything else groups by `day.date` (DAY), `day.date.with(previousOrSame(weekStart))` (WEEK), `day.date.withDayOfMonth(1)` (MONTH), or `day.date.withDayOfYear(1)` (YEAR), then maps each group to a single `ReadingPeriod` whose `from`/`to` bracket the group and whose `totalMs` is the group sum.

The comment is significant: the first and last week of a month are clipped to that month. This keeps every bar inside the range the headline describes while still respecting the first day of the reader's local calendar week. A bar that straddled two months would look like it belongs to neither caption.

Because `stats.recent` may be shorter or longer than four weeks depending on the selected range, the ViewModel maintains a separate 28-day consistency window and pads it with `padConsistencyWindow(days, today)`, which looks each offset up in a `byDate` map and fills blanks with `ReadingDay(date, 0L)`. If the selected span starts inside the consistency window (for example selecting this week), the server is asked for that narrower window separately so the heatmap is not built from unrelated range data.

**Section sources**
- [StatsChart.kt:1-56](file://app/src/main/kotlin/com/chmouel/liseur/domain/StatsChart.kt#L1-L56)
- [ReadingStatsViewModel.kt:800-889](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L800-L889)

### Cross-device aggregation and double-counting avoidance

ADR-0021 states the required union explicitly: `server + captured local - actual server overlap`. The critical constraints are:

- The overlap must use the *measured* duration the server counted, not the wall-clock duration of the original upload. A pre-capacity upload that stored ten wall-clock minutes for thirty measured minutes must subtract ten when adding the local thirty.
- All three inputs describe one immutable set of local candidates and one coherent server snapshot.
- An acknowledgement cannot establish whether a cached server answer contains a sitting — the reply could have been lost, or the successful upload newer than the cache. Maximum alone loses reading that only one source knows about.
- Exact overlap proof is mandatory. Legacy aggregate endpoints provide none; until a supported complete snapshot can be obtained, the dashboard shows `THIS_DEVICE` and does not publish independently fetched summary, works, and calendar answers as an exact cross-device result.
- Missing calendar chunks, incompatible historical attribution, malformed numbers, and oversized evidence require the same fallback.

`RemoteStatsCache` and `LiseurSyncSnapshots` implement the transport and validation around that rule. `CapturedStatsSessions` captures the payload (including the persistence-layer bytes) before a first request, replays it even after an alias changes, and treats only a structured atomic `unknown_work` refusal as replaceable. Rekeying and forgetting `session_transmission` happen with the account. A same-account reconnect can change the server's device id, so retried payloads and session ids remain unchanged; a reply confirms the current device only when `accepted` equals the entire batch size.

For the accounting amendment:

- Use the account timezone for an exact merge, assigning each sitting whole to its ending day. Use the phone timezone for local-only statistics. Keep both comparison periods local in the phone timezone, even when the dashboard uses the account timezone, and preserve their shared wall-clock cutoff.
- Compute streaks from the union of positive-activity days, including days outside the selected totals range.
- A sitting without retained evidence is not itself a reason to abandon the merge. If evidence is unknown, the sitting is rebuilt as it would have been sent and offered as a candidate. If it predates the evidence table or `forgetSyncPeer` dropped the record, an acknowledgement settles nothing either way — it is rebuilt.
- Letting the server rule is safe because it answers on identity first: a candidate whose `session_id` it has never seen is ignored and stays `complete`; one it holds is matched and named in the overlap; a rebuild it disagrees with is refused as `candidate_payload_mismatch` and this app falls back to local-only.
- A rebuild needs a work alias and a device id. A book with no usable alias on this peer is the one exception — it has never once been selected to be sent, so the server cannot be holding it; it is counted here and the period carries on. Without a device id the sitting can be neither offered nor assumed absent, so the merge is refused rather than counted. A blank device key is refused for the same reason.

**Section sources**
- [0021-cross-device-reading-statistics.md:1-200](file://docs/adr/0021-cross-device-reading-statistics.md#L1-L200)
- [ReadingStatsViewModel.kt:890-1185](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L890-L1185)

### Example queries against the stats repositories

The following query shapes are the ones callers reach through, derived directly from the DAO interfaces.

| Query | Source | Semantics |
| --- | --- | --- |
| `ReadingSessionDao.insert(session)` | `ReadingSession.kt` | Insert a raw `ReadingSession` row. |
| `ReadingSessionDao.insertAll(sessions)` | `ReadingSession.kt` | Bulk insert. |
| `ReadingSessionDao.insertIgnoringConflicts(session)` | `ReadingSession.kt` | Idempotent insert keyed on the unique `remote_session_id` index. |
| `ReadingSessionDao.byRemoteSessionId(remoteSessionId)` | `ReadingSession.kt` | Lookup a remote row by its cross-device identity. |
| `ReadingSessionDao.assignRemoteSessionIdIfNull(id, remoteSessionId)` | `ReadingSession.kt` | Assign a deterministic identity once, conditionally. |
| `ReadingSessionDao.localSessionsForSync()` | `ReadingSession.kt` | Closed, locally recorded, non-imported, non-pulled sessions with progressions, ordered `started_at, id`. |
| `ReadingSessionDao.localSessionsForBookSync(bookUrl)` | `ReadingSession.kt` | Same filter scoped to one book. |
| `ReadingSessionDao.bookKeysWithPrefix(prefix)` | `ReadingSession.kt` | Distinct `book_url` values starting with a prefix. |
| `ReadingSessionDao.moveBook(from, to)` | `ReadingSession.kt` | Repoint retained sessions from one key to another. |
| `ReadingSessionDao.checkpoint(id, totalMs, atMillis, progression)` | `ReadingSession.kt` | Idempotent partial-write on open sessions. |
| `ReadingSessionDao.finish(id, totalMs, atMillis, progression)` | `ReadingSession.kt` | Close a session and settle idle accounting. |
| `SessionImportSourceDao.sessionIdFor(archivedUrl, startedAt)` | `SessionImportSource.kt` | Detect a previously-imported copy of this archive entry. |
| `SessionImportSourceDao.record(source)` | `SessionImportSource.kt` | Replace on primary-key conflict. |
| `SessionImportSourceDao.reassign(fromSessionId, sessionId)` | `SessionImportSource.kt` | Hand archived identities to a replacement row. |
| `SessionImportSourceDao.all()` | `SessionImportSource.kt` | Scan all import origins. |

**Section sources**
- [ReadingSession.kt:100-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L100-L200)
- [SessionImportSource.kt:30-53](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SessionImportSource.kt#L30-L53)

### How the charts bind values and handle missing or partial data after reconciliation

The ViewModel owns the binding between domain objects and Compose state:

- `state` combines `local`, `_snapshot`, `_failed`, `accounts`, and `_weeklyGoalMinutes`. `local` is a single shared `Flow` combining `sessionDao.observeAll()`, `bookDao.observeAll()`, `progressDao.observeProgressions()`, and `_window`, computed on `Dispatchers.Default` and `shareIn(viewModelScope, WhileSubscribed(5000), replay = 1)`. Sharing it means the dashboard and an open book page read one answer instead of each walking the three DAO observations and the whole library again.
- `serverEstimateFor(bookUrl)` is a second combined flow that reads `work.totals.books.byBookUrl[bookUrl]`, bound to the currently-visible snapshot so different snapshots cannot serve each other.
- `forBook(bookUrl)` returns `BookReadingStatsUiState.Loading → Empty → Ready`. For a book row found in the merged stats, the local book page recomputes the per-book `dailySeries` and the per-book `progressionPerHour`. The comment documents that the pace stays local regardless of provenance: the server sends totals, not hours-per-hour, so a book without an estimate from the server is still paced by what was read here.

Missing/partial-data handling:

- `padConsistencyWindow(days, today)` turns sparse series into a fixed 28-slot array of `ReadingDay`, filling blanks with zero-duration days.
- When the selected span begins after the consistency window, the ViewModel does not show a partially-padded heatmap from unrelated range data — it asks the server for the narrower window explicitly.
- A `recent` series built only from local days would draw a reader's whole-year laptop history blank, so the merge prefers `supplied = localByDate.keys + minutesByDate.keys` and maps missing dates from `minutesByDate`.
- After reconciliation, `longestSessionMs` is hard-reset to `0L` because only the local side can compute it; `booksByDay` is cleared for the same reason. A caller asking for either on a merged result should expect empty/zero.
- `hideBrieflyReadBooks()` is applied after the union so short contributions qualify together — books below `2 * 60_000L` are filtered from the list, and `booksRead` / `booksFinished` are recomputed over the visible subset.
- `stats.isEmpty` is `totalMs <= 0 && books.isEmpty()`, so the absence of sessions is distinguished from a genuinely empty aggregate.

**Section sources**
- [ReadingStatsViewModel.kt:560-889](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L560-L889)
- [ReadingStatsViewModel.kt:1140-1185](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1140-L1185)

### ADR-0060 visibility contract

ADR-0060 amends ADR-0021's fallback behavior. When a liseur-sync account is set up and its token can read statistics, the screens show the server's figures *only* — adding this device's sittings the server does not hold yet through the same union and overlap rules.

The visible behaviors are:

- While the first answer for a span is on its way, the screen shows the loading indicator, not this device's figures.
- A refresh for the same span keeps the current answer on screen until the new one replaces it. A failed refresh leaves it there.
- When no answer can be shown for the span (server unreachable or merge refused), the screen says so and offers to try again.
- The union is computed from the sittings the answer was proved against, so a sitting recorded or uploaded in between does not invalidate it. The next refresh includes it.
- A reply that moved while the server was answering is asked for again a few times before the screen gives up.
- The comparison with the previous period is the server's or none. One worked out from this device alone is not put beside every device's figures.

Without a liseur-sync account, with another server kind, or with a token that lacks the `read-insights` scope, the screens show this device's figures. `StatsAccount.from(server)` derives both `identity` and `serverOnly` from the same server row so a screen can never see a new account paired with the old one's capability answer. A 403 clears that scope, so a token that loses it falls back to this device on its own, including when an earlier answer was on screen.

`RefreshInvalidation` and the stale-attempt loop in `refreshServerInsights()` implement this: the function samples the clock, captures a `token = ++generation`, cancels any prior `refresh`, discovers context, reads the snapshot, and retries up to `STALE_ATTEMPTS` (three) times before calling `source.movedOn<Unit>()` and recording `_failed`. Inside the loop it re-checks `_window.value.asked() == window.asked()` at every decision point, and drops any answer whose revision does not match the most recent successful one.

**Section sources**
- [0060-server-stats-when-liseur-sync-is-set-up.md:1-53](file://docs/adr/0060-server-stats-when-liseur-sync-is-set-up.md#L1-L53)
- [ReadingStatsViewModel.kt:200-350](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L200-L350)
- [ReadingStatsViewModel.kt:350-559](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L350-L559)
- [ReadingStatsViewModel.kt:1120-1185](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1120-L1185)

## Dependency Analysis

```mermaid
graph TB
    VM["ReadingStatsViewModel"] --> DS["ReadingSessionDao"]
    VM --> BD["BookDao"]
    VM --> PD["ReadingProgressDao"]
    VM --> LP["LiseurSyncSnapshots"]
    VM --> RP["RemoteStatsRefresh"]
    VM --> AS["AppSettingsRepository"]
    DS --> RS["ReadingSession"]
    DS --> SRS["SessionImportSource"]
    LP --> RSPC["RemoteStatsCache"]
    RSPC --> RSDao["ReadingSessionDao"]
    VM --> Domain["domain.*"]
    Domain --> StatsRange["StatsRange"]
    Domain --> StatsChart["StatsChart"]
    Domain --> ReadingStats["ReadingStats"]
```

**Diagram sources**
- [ReadingStatsViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1-L200)
- [ReadingSession.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L1-L200)

Coupling observations grounded in the code:

- `ReadingStatsViewModel` depends on five repository/interfaces. Most are constructor-injected defaults (`AppSettingsRepository?`, `LiseurSyncSnapshots?`, `RemoteStatsRefresh?`), which makes tests construct a view model with just a `ReadingSessionDao`, a `BookDao`, a `ReadingProgressDao`, and fake flows.
- The dependency on `AppSettings` is guarded: `settings?.let { store -> ... }` ensures a view model constructed without it does not fail — the factory always supplies one, but the injection site tolerates omission.
- `ReadingStats` depends on no persistence layer at all. `SessionSpan` is the narrowest bridge between storage and computation.
- `mergeDashboard` is `internal fun` on the ViewModel companion object rather than a free-floating utility, which keeps the signature tight to its callers but makes it testable via a `factory(): ViewModelProvider.Factory` that routes through `container.container.syncSnapshots` and `container.remoteStatsRefresh`.
- No component imports a Compose type, so the domain layer remains testable against plain Kotlin — the comments in `readingStats()` document this explicitly: the sums are done here rather than in SQL because "which day was that" is not a question SQL can answer without being told a timezone.

Potential circular dependencies are structurally impossible: the dependency graph is acyclic between these modules, and all cross-module references flow inward from UI toward domain and persistence.

**Section sources**
- [ReadingStatsViewModel.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1-L200)
- [ReadingStatsViewModel.kt:1140-1185](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1140-L1185)

## Performance Considerations

The statistics screen touches two heavy subsystems — the full session history and the full book catalog — on every rotation or configuration change. Several mechanisms prevent repeated work:

1. **Shared cold flow.** `local = combine(...).flowOn(Dispatchers.Default).shareIn(viewModelScope, WhileSubscribed(STOP_TIMEOUT_MS), replay = 1)` caches the last emission for the lifetime of the subscribing route. The comment documents the cost avoided: "as a cold flow every extra consumer walked the three DAO observations and the whole library again for a single book's spans." `STOP_TIMEOUT_MS = 5_000L` is described as long enough to survive a rotation without recomputing.
2. **Distinct emissions.** `accounts.distinctUntilChanged()` and `liveAccounts.map { it.identity }.distinctUntilChanged()` suppress spurious recompositions caused by account metadata changing without an actual identity change. `range` and `weekStart` are likewise observed through the single `StatsWindow` value rather than separately.
3. **Single `StatsWindow`.** The comment explains that the span, the day it ends on, the time of day it has reached, the day the reader's week begins and the zone are a single question — sampling any two separately risks resolving "this week" twice across midnight and getting different results. Grouping them into one value also makes an answer refusable, since a `combine` does not synchronise its inputs and a server reply can arrive between a range change and the local recomputation.
4. **Generation tokens.** `refreshServerInsights()` increments `generation` on every attempt and checks `token != generation` at multiple points. A cancelled refresh cannot clobber a newer one.
5. **`resampleClock()` guard.** Moving the window advances `zone`, `today`, and `timeOfDay` from one clock reading; only if the effective `asked()` value changed — or the server's timezone date changed — does it increment the generation and cancel the active refresh. This avoids spinning on every frame.
6. **Clock sampling cadence.** `obseveLiveInsights()` samples the clock every `CLOCK_SAMPLE_MS` (60 seconds) and triggers `refreshServerInsights()` on each sample; the window's `timeOfDay` travels in the `StatsWindow` tag so a response fetched at four o'clock is still valid for the question asked at five. A separate `COMPARISON_REFRESH_MS` (5 minutes) refresh loop keeps the comparison percentage fresh against the evolving cutoff without re-querying the server more often.
7. **Stale-answer retry budget.** `STALE_ATTEMPTS = 3` limits the number of repeats when a reply goes stale while being read. Exceeding it calls `source.movedOn<Unit>()` rather than looping forever.
8. **`CONSISTENCY_WINDOW_DAYS = 28`** is a fixed constant, not recomputed per emission, so padding is O(28) rather than proportional to history.
9. **`dailyWindowSeries` early exit.** If `span < 0` it returns `emptyList()` immediately, avoiding allocation for out-of-range queries.
10. **`readingPeriods` short circuit.** `if (days.isEmpty()) return emptyList()` avoids iterating the entire series when the head has nothing to show.

Practical guidance for callers extending this system:

- Always add data to the `local` combined flow when introducing a new source of session or book data, rather than triggering a manual `refreshServerInsights()` call.
- Prefer adding a branch to `readingStats()`'s existing pipeline over maintaining a second parallel sum. The comment on `readingStats()` states plainly: the sums are done in Kotlin, not SQL, precisely because the answer must be computed against the zone in force when asked.
- Do not introduce rolling window ranges into `StatsRange`; ADR-0018 explicitly retired them because a rolling window has no previous calendar period to name and shifts both endpoints every morning.
- Never compare a figure from this device against a figure from the server: ADR-0018's section on mixed sourcing lists two concrete failure modes (server calendar days overlapping device days, and one side timing out while the other succeeds).

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

Common symptoms and their material causes, based on the defensive paths in this system:

| Symptom | Likely cause | Where to look |
| --- | --- | --- |
| Chart jumps from local numbers to merged numbers on one tap | Server answered after local readiness. Fix: ADR-0060 says the server's answer should be shown only; check `StatsAccount.from(server)` returns `serverOnly = true`. | [ReadingStatsViewModel.kt:1120-1185](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L1120-L1185) |
| Headline is local, list is smaller than the total | Merged `mergeDashboard` was not applied, or `elsewhere` was filtered out because `insight.title` was empty. Verify `serverBooks?.elsewhere.orEmpty()` is populated. | [ReadingStatsViewModel.kt:890-1185](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L890-L1185) |
| Percentage flips between "more" and "less" during one visit | The cutoff was sampled twice, putting the baseline past its own last day. `StatsWindow.asked()` strips `timeOfDay` exactly to prevent this. | [ReadingStatsViewModel.kt:260-330](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L260-L330) |
| Streak reports a month-long run as seven days | Window applied to `streakDays`. The fix is already implemented: `streakDays(recorded, zone, today)` runs over the entire session list, before `range.startDate(...)`. | [ReadingStats.kt:250-300](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L250-L300) |
| Imported reading orders at import time | `read_at` was not populated. Check the import path takes the remote time (Komga `readDate`, calibre-web `modified`, lisez-sync `client_ts`) into `read_at` and clamps it to now. | [0032-imported-reading-keeps-its-own-time.md:1-194](file://docs/adr/0032-imported-reading-keeps-its-own-time.md#L1-L194) |
| Imported minutes appear twice after restoring a backup | `SessionImportSource.sessionIdFor(archivedUrl, startedAt)` returned null, so `record` inserted a new row; verify the primary key matches. | [SessionImportSource.kt:20-53](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SessionImportSource.kt#L20-L53) |
| Session time disappears after a crash | The session was never closed. `ReadingSessionDao.finish(...)` is the only write that sets `ended_at`; a late checkpoint after closing is intentionally ignored. | [ReadingSession.kt:140-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L140-L200) |
| Cross-device merge refuses and shows this-device-only | Evidence unknown with no device id, or a `candidate_payload_mismatch` rebuild rejection. A blank device key refuses for the same reason as a missing one. | [0021-cross-device-reading-statistics.md:150-316](file://docs/adr/0021-cross-device-reading-statistics.md#L150-L316) |
| A 403 on insights is silent | The `read-insights` scope must be recorded; `introspect()` reads the five existing scopes but not this one unless the pairing flow minted it. | [0021-cross-device-reading-statistics.md:1-100](file://docs/adr/0021-cross-device-reading-statistics.md#L1-L100) |
| Pace is unexpectedly low | Pre-progression sessions are excluded from both numerator and denominator in `progressionPerHour`. If only those remain, the function returns `null`. | [ReadingStats.kt:520-560](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L520-L560) |
| Comparison shows "Less" midday then "Same" at midnight | The cutoff proration is working as designed: a running sitting contributes only the share elapsed by the time of day, so the current period shrinks as the day progresses. See ADR-0018. | [0018-period-over-period-reading-comparison.md:60-140](file://docs/adr/0018-period-over-period-reading-comparison.md#L60-L140) |

**Section sources**
- [ReadingStatsViewModel.kt:200-559](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L200-L559)
- [ReadingStatsViewModel.kt:890-1185](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L890-L1185)
- [ReadingStats.kt:250-560](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L250-L560)
- [ReadingSession.kt:140-200](file://app/src/main/kotlin/com/chmouel/liseur/data/db/ReadingSession.kt#L140-L200)
- [SessionImportSource.kt:20-53](file://app/src/main/kotlin/com/chmouel/liseur/data/db/SessionImportSource.kt#L20-L53)

## Conclusion

The reading statistics system is organized as a thin persistence layer, a timezone-aware pure domain layer, and a single integration ViewModel. Time accumulates in `ReadingSession` against a monotonic clock so clock corrections are inert, and `SessionImportSource` guarantees imported histories are credited once and retain their real timing rather than the import time. `ReadingStats`, `StatsRange`, and `StatsChart` decompose the problem into three focused pieces: per-window aggregation with an intentionally wide streak/first-read horizon, calendar-aligned range selection with a documented fallback for retired ids, and period-aware chart binning. Period-over-period comparison is deliberately confined to local data — ADR-0018 identifies two precise ways a mixed-source comparison lies. Merging follows `server + captured-local - actual-server-overlap`, with exact overlap proof enforced and every failure falling back to `THIS_DEVICE`; when liseur-sync is configured ADR-0060 raises the stakes further by hiding local-only figures entirely until the server can prove its answer.

The UI layer's single most important performance decision is the shared `shareIn(..., STOP_TIMEOUT_MS = 5000)` cache on the `local` flow, which prevents recomputing the full session-to-stats reduction on every recomposition. Coupled with `distinctUntilChanged` on accounts, `StatsWindow.asked()` tagging on every server reply, `resampleClock()` gating, and a bounded stale-attempt loop, the screen stays responsive while preserving the invariant that the headline, the bars, the heatmap and the by-book rows always describe one span.

**Section sources**
- [ReadingStats.kt:1-200](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L1-L200)
- [ReadingStats.kt:574-664](file://app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStats.kt#L574-L664)
- [ReadingStatsViewModel.kt:560-889](file://app/src/main/kotlin/com/chmouel/liseur/ui/stats/ReadingStatsViewModel.kt#L560-L889)

## Appendices

### ADR cross-reference summary

| ADR | Title | Relevance to this system |
| --- | --- | --- |
| 0018 | Period-over-period reading comparison | Defines the calendar-aligned span selection, the `through` wall-clock cutoff, the proration rule for a running sitting, the double-space percentage arithmetic, and the ban on mixed-source comparisons. Also retires rolling window ids and wires them through `StatsRange.fromId()`. |
| 0021 | Cross-device reading statistics | Defines the `server + captured local - actual server overlap` union, requires exact overlap proof, mandates `read-insights` scoping, requires listing server-known-but-not-local works, and specifies the `session_transmission` accounting and rebuild rules. |
| 0032 | Imported reading keeps the time it was read | Distinguishes `read_at` (display ordering) from `updated_at` (derived op id material), clamps remote time to now, and fixes the shuffle that occurred when a fresh device imported in batches of 25. |
| 0060 | Server stats when liseur-sync is set up | Changes the visibility rule from "show local then jump to merged" to "wait for the server or show unavailable", and converts certain refusals into visible errors rather than silent smaller numbers. |

**Section sources**
- [0018-period-over-period-reading-comparison.md:1-200](file://docs/adr/0018-period-over-period-reading-comparison.md#L1-L200)
- [0021-cross-device-reading-statistics.md:1-316](file://docs/adr/0021-cross-device-reading-statistics.md#L1-L316)
- [0032-imported-reading-keeps-its-own-time.md:1-194](file://docs/adr/0032-imported-reading-keeps-its-own-time.md#L1-L194)
- [0060-server-stats-when-liseur-sync-is-set-up.md:1-53](file://docs/adr/0060-server-stats-when-liseur-sync-is-set-up.md#L1-L53)