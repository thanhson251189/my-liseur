# ReadingPositionPublisher: Ordered Persistence Pipeline

<cite>
**Referenced Files in This Document**
- [ReadingPositionPublisher.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt)
- [ReadingPositionPublisherTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisherTest.kt)
- [PositionSyncWorker.kt](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [ReaderViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt)
- [BookOrbitLocalPositionWriter.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitLocalPositionWriter.kt)
- [BookOrbitPositionAgreement.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt)
- [ListeningCheckpoints.kt](file://app/src/main/kotlin/com/chmouel/liseur/readaloud/ListeningCheckpoints.kt)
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

`ReadingPositionPublisher` is the persistence pipeline for reader positions in the Liseur Android e-reader application. It exists outside the reader's lifecycle so that a page accepted while the activity is still alive survives activity destruction, and it runs all position work in strict sequence so that network coordination never observes a revision older than the locator that prompted it. Every call that touches the queue is serialized through a single `Channel<Event>` consumer coroutine; callers only enqueue events and sometimes await a `CompletableDeferred` that the consumer completes once the relevant write has committed or an ordered action has run.

The publisher carries more than a plain locator. Each `PositionUpdate` attaches progression, reading-time statistics, BookOrbit place-agreement fields, and a few flags that control whether network sync should be signalled and whether the update represents resuming a book. When a publish or completion commit fails, the injury is tracked per book and exposed through a shared failure flow, but the consumer loop itself keeps running so later writes are not blocked by earlier ones.

## Project Structure

The class lives under the `sync` package alongside the background synchronizer that consumes the database rows it writes. Its primary construction site is the application container, which binds the lambda arguments into real `FinishedState`, `LatestPositionSync`, `BookOrbitLocalPositionWriter`, and `PositionSyncWorker` collaborators. Readers invoke the public surface from `ReaderViewModel` during page turns, when they ask the user to choose between their own position and a remote one, and when the screen closes.

```mermaid
graph TB
    subgraph "Reader"
        VM["ReaderViewModel"]
        ACT["ReaderActivity"]
    end

    subgraph "Sync Pipeline"
        RPP["ReadingPositionPublisher<br/>Channel&lt;Event&gt; consumer"]
        SYNC["LatestPositionSync"]
        WORKER["PositionSyncWorker"]
    end

    subgraph "Persistence"
        STORE["BookOrbitLocalPositionWriter<br/>persist"]
        FINISHED["FinishedState"]
        DB[("Database")]
    end

    VM -->|publish / completeBook / flush| RPP
    ACT -->|afterQueuedWrites| RPP
    RPP -->|store / complete| STORE
    STORE --> DB
    RPP -->|refreshFinished / markFinished| FINISHED
    RPP -->|latestSync.signal| SYNC
    SYNC -->|request| WORKER
    WORKER --> DB
```

**Diagram sources**
- [ReadingPositionPublisher.kt:44-130](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L44-L130)
- [AppContainer.kt:1294-1310](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1294-L1310)
- [PositionSyncWorker.kt:25-55](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L25-L55)

**Section sources**
- [ReadingPositionPublisher.kt:44-130](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L44-L130)
- [AppContainer.kt:1294-1310](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1294-L1310)

## Core Components

### PositionUpdate fields and semantics

`PositionUpdate` is an immutable snapshot produced on every page turn or listening checkpoint. The required fields identify the target book and the exact locator, while the optional fields carry progress, reading pace, and BookOrbit agreement metadata. The remaining fields act as control signals for the persistence path.

| Field | Type | Semantics |
| --- | --- | --- |
| `bookUrl` | `String` (required) | Target book identifier used to key outstanding injuries and to address sync work. |
| `locatorJson` | `String` (required) | Persisted locator for the position being saved. |
| `progression` | `Double?` | Progress fraction used to derive the written status name through `readingStatusFor`. |
| `readingSecondsPerPosition` | `Double?` | Seconds elapsed per saved position carried through for analytics. |
| `readingPaceSamples` | `Int?` | Number of pace samples collected since the last sample reset. |
| `readingPaceElapsedMs` | `Long?` | Accumulated pace elapsed time included in the same update. |
| `readingPaceEvidence` | `Double?` | Pace evidence value attached to the move. |
| `updatedAt` | `Long` (required) | Timestamp for the persisted row. |
| `bookOrbitCfi` | `BookOrbitLocalCandidate?` | Verified local candidate whose book URL, href, and locator match this move. |
| `bookOrbitApproximate` | `BookOrbitApproximateOffer?` | An approximate BookOrbit opening this move accepts, agreed in the same write. |
| `bookOrbitApproximateDeclined` | `BookOrbitApproximateOffer?` | An approximate BookOrbit place this move declines, without adopting it. |
| `bookOrbitPull` | `BookOrbitPullOffer?` | A verified BookOrbit place the reader opened at and moves on from, agreed in the same write. |
| `bookOrbitDeclined` | `BookOrbitPullOffer?` | A BookOrbit catch-up offer this move reads on past, keeping this device's place. |
| `readAt` | `Long` | When the reading happened; defaults to `updatedAt`. A listening checkpoint is written after the sentence was heard. |
| `signalSync` | `Boolean` | When `false` for a local-only save, no attempt to trigger a separate sync is made. Default is `true`. |
| `resumesReading` | `Boolean` | Marks the update as resuming reading; downstream writers map it into the finished-status decision. |

The writer translates these fields further. `BookOrbitLocalPositionWriter.save` forwards `resumesReading` into the progress row, rejects BookOrbit offers whose context does not match the update's own book URL, and emits the pulled and declined offers to the agreement repository. `resumesReading` can therefore flip what status is stored when a position is persisted rather than passing through to the finish flag alone.

**Section sources**
- [ReadingPositionPublisher.kt:17-43](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L17-L43)
- [BookOrbitLocalPositionWriter.kt:13-40](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitLocalPositionWriter.kt#L13-L40)
- [BookOrbitPositionAgreement.kt:24-36](file://app/src/main/kotlin/com/chmouel/liseur/data/bookorbit/BookOrbitPositionAgreement.kt#L24-L36)

### Construction parameters

| Parameter | Type | Role |
| --- | --- | --- |
| `scope` | `CoroutineScope` | Hosts the single consumer coroutine that drains the event channel. |
| `overrideFor` | `suspend (String) -> FinishedOverride` | Resolves the effective finishing override for a book before computing its persisted status name. |
| `persist` | `suspend (PositionUpdate, String?) -> Unit` | Writes the update plus the derived status wire name. Returns `false` when nothing reached disk. |
| `refreshFinished` | `suspend (String) -> Unit` | Reloads finished-state data from progress after a position commits. |
| `markFinished` | `suspend (String) -> Unit` | Records the book as finished without the reporting hook. |
| `latestSync` | `LatestPositionSync` | Coalesces position change signals into one background request per book. |
| `scheduleClose` | `(String) -> Unit` | Enqueues a push for the closed book and notifies the reading tracker. |
| `onError` | `(String, Throwable) -> Unit` | Error reporter invoked on failed retries and on failures of queued actions. |
| `beginCompletionReport` | `() -> () -> Unit` | Captures a usage-reporting closure that may be deferred until the completion actually proceeds. |
| `markFinishedWithReport` | `suspend (String, () -> Unit) -> Unit` | Optional variant of `markFinished` that receives the capture for controlled execution. |

`AppContainer` wires all of them. `persist` points at `BookOrbitLocalPositionWriter(database).save`, `refreshFinished` uses `finishedState.refreshFromProgress`, `markFinished` uses `finishedState.recordFinished`, and `markFinishedWithReport` passes the report into `finishedState.recordFinished(book, report)`. `scheduleClose` pushes the book into `PositionSyncWorker` and calls `readingTracker.bookChanged`. `beginCompletionReport` wraps `usageReporting.beginSession()` and reports `BOOK_FINISHED` when executed, which lets the reader capture session state before the completion is known to succeed.

**Section sources**
- [ReadingPositionPublisher.kt:44-53](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L44-L53)
- [AppContainer.kt:1294-1310](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1294-L1310)

### Event types inside the Channel

The private `sealed interface Event` hierarchy defines five message variants the consumer dispatches in arrival order.

```mermaid
classDiagram
    class Event {
        <<interface>>
    }
    class Position {
        +update : PositionUpdate
    }
    class Complete {
        +bookUrl : String
        +report : () -> Unit
    }
    class Close {
        +bookUrl : String
    }
    class Barrier {
        +action : suspend () -> Unit
    }
    class Flush {
        +bookUrl : String
        +answer : CompletableDeferred~Boolean~
    }
    class Ordered {
        +action : suspend () -> Unit
        +answer : CompletableDeferred~Result~Unit~~
    }
    Event <|-- Position
    Event <|-- Complete
    Event <|-- Close
    Event <|-- Barrier
    Event <|-- Flush
    Event <|-- Ordered
```

**Diagram sources**
- [ReadingPositionPublisher.kt:63-78](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L63-L78)

## Architecture Overview

The reader produces `PositionUpdate` objects and enqueues them through `publish`, while screen exits enqueue `Complete` and `Close`. The single consumer coroutine owns both the queue and the `outstanding` map, so no other thread can mutate the injury tracking at the same time. Completion and recency writes are always dispatched ahead of continuation selection because the event ordering guarantees that, and `afterQueuedWrites` plus `inOrder` let callers force specific operations to remain in that line.

```mermaid
sequenceDiagram
    participant Reader as "ReaderViewModel"
    participant Publisher as "ReadingPositionPublisher"
    participant Consumer as "Consumer Coroutine"
    participant Writer as "BookOrbitLocalPositionWriter"
    participant Finish as "FinishedState"
    participant Sync as "LatestPositionSync"

    Reader->>Publisher: publish(PositionUpdate)
    Publisher->>Consumer: Channel.unlimited send
    Note over Consumer: lastReaderBook updated by producer
    Consumer->>Consumer: store(update)
    Consumer->>Writer: persist(update, wireName)
    Writer-->>Consumer: stored = true/false
    alt stored
        Consumer->>Finish: refreshFinished(bookUrl)
        Consumer->>Sync: signal(bookUrl)
    else not stored
        Consumer->>Consumer: hurt(bookUrl, Injury.POSITION)
        Consumer->>Publisher: _failures.emit(bookUrl)
    end
    Reader->>Publisher: flushLastReader()
    Reader->>Publisher: flush(bookUrl)
    Publisher->>Consumer: Event.Flush(answer)
    Consumer-->>Publisher: outstanding.isEmpty()
```

**Diagram sources**
- [ReadingPositionPublisher.kt:60-130](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L60-L130)
- [ReadingPositionPublisher.kt:184-217](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L184-L217)
- [ReaderViewModel.kt:2161-2186](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2161-L2186)

## Detailed Component Analysis

### Construction and the consumer loop

Construction stores the `Channel<Event>(Channel.UNLIMITED)`, exposes `_failures` as `SharedFlow<String>`, creates `outstanding` keyed by book URL, and lazily sets `lastReaderBook`. The init block launches one coroutine that loops forever over `events`.

The loop branches on event type:

- `Event.Position(update)` → `store(update)`
- `Event.Complete(bookUrl, report)` → `complete(bookUrl, report)`
- `Event.Close(bookUrl)` → `scheduleClose(bookUrl)`
- `Event.Barrier(action)` → `ran(action)`
- `Event.Flush(bookUrl, answer)` → completes `answer` with `outstanding[bookUrl].isNullOrEmpty()`
- `Event.Ordered(action, answer)` → completes `answer` with `ran(action)`

Because `run` returns a `Result<Unit>` that the `Ordered` branch hands straight to `answer.complete`, the caller of `inOrder` resumes only after the action finished or threw. All non-cancellation exceptions thrown by barrier actions are caught there and sent to `onError` instead of aborting the consumer loop.

The `finally` block executes when the consumer's scope cancels. It first calls `events.close()` so no new send will queue indefinitely, then drains any leftover `Flush` and `Ordered` entries. Leftover flush answers become `false`; leftover ordered answers become `Result.failure(CancellationException(...))`. Barriers left in the drain are skipped deliberately — the documentation notes that closing the door before draining avoids accepting a flush that would otherwise be waited on forever.

```mermaid
flowchart TD
    Start(["Consumer loop"]) --> Read{"events.receive<br/>next event?"}
    Read -->|position| Store["store(update)"]
    Read -->|complete| Complete["complete(bookUrl, report)"]
    Read -->|close| Close["scheduleClose(bookUrl)"]
    Read -->|barrier| RunBarrier["ran(action)"]
    Read -->|flush| AnswerFlush["answer.complete(outstanding[url] empty)"]
    Read -->|ordered| AnswerOrdered["answer.complete(ran(action))"]
    Store --> Continue(["loop again"])
    Complete --> Continue
    Close --> Continue
    RunBarrier --> Continue
    AnswerFlush --> Continue
    AnswerOrdered --> Continue
    Read -->|empty and scope cancelled| Shutdown["events.close()<br/>drain left events"]
    Shutdown --> End(["consumer stopped"])
```

**Diagram sources**
- [ReadingPositionPublisher.kt:102-130](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L102-L130)

**Section sources**
- [ReadingPositionPublisher.kt:60-130](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L60-L130)

### Ordering guarantees

Three mechanisms enforce ordering across the queue boundary.

First, completion and recency writes precede continuation selection because both `Event.Complete` and `Event.Close` are ordinary queue items arriving after the position item for the same page turn. The `flushLastReader` comment states the intent directly: continuation selection must see completion and recency writes, not just the old locator.

Second, `afterQueuedWrites(action)` enqueues `Event.Barrier(action)` and is the documented placement for operations such as dropping the open-book fence. Because it enters the same queue as page turns, a fence cannot jump ahead of a page still waiting to persist, which prevents a background pull from landing between the write and the fence release.

Third, `inOrder(action)` enqueues `Event.Ordered(action, answer)` and awaits the returned result. This lets a status choice take its place in the same line as page turns: movement accepted after the call is ordered after the action, while movement accepted before the call is already on disk when the action begins. The action itself runs in the consumer, so it can write the status directly without re-entering the queue.

| Guarantee | Mechanism | Caller Example |
| --- | --- | --- |
| Completion before continuation | `Event.Complete` follows `Event.Position` in queue order | `flushLastReader`, sync-question path in `ReaderViewModel` |
| Fence after previous pages | `Event.Barrier` | `afterQueuedWrites` around `fence.leave(bookId)` |
| Status choice in the same line as turns | `Event.Ordered` returning `Result<Unit>` | `inOrder { restore(...) }` |

**Section sources**
- [ReadingPositionPublisher.kt:131-183](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L131-L183)
- [ReaderViewModel.kt:3727-3735](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L3727-L3735)
- [AppContainer.kt:1344-1347](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1344-L1347)

### publish, completeBook, closeBook, flush, flushLastReader, inOrder

`publish(update)` records `lastReaderBook = update.bookUrl` and tries to send `Event.Position(update)`. It returns the success of the channel send, which means `true` only proves the channel accepted the event — not that the Row persisted it. That distinction is exactly why `flush` exists.

`completeBook(bookUrl)` updates `lastReaderBook` and sends `Event.Complete(bookUrl, beginCompletionReport())`. The captured report closure is held by the event, so its allowed state is captured at enqueue time but executed only when the completion is processed. Already-finished books skip the write entirely, avoiding duplicate revisions.

`closeBook(bookUrl)` updates `lastReaderBook` and sends `Event.Close(bookUrl)`, which routes to `scheduleClose` and ultimately enqueues `PositionSyncWorker.pushBook` plus a reading-tracker notification.

`flush(bookUrl)` allocates a `CompletableDeferred<Boolean>`, tries to send `Event.Flush(bookUrl, answer)`, and awaits it. If the send fails because the consumer is gone, it returns `false` instead of hanging. Inside the consumer, the pending set for the requested book is inspected and answered — the answer is produced on the consumer side specifically so it cannot race the asynchronous failures flow in the way a concurrently collected failure emission could.

`flushLastReader()` is a shorthand that looks up `lastReaderBook` and delegates to `flush`, returning `true` when no book has been published yet. Callers such as the sync-question path use it to guarantee prior position writes before presenting choices.

`inOrder(action)` is the synchronous-seeming wrapper around `Event.Ordered`. It throws `CancellationException("No reading position publisher is listening")` if the queue cannot accept the entry, and propagates any failure the action produced through `getOrThrow()` on the awaited result. The private `ran(action)` helper catches non-cancellation throwables, reports them through `onError`, and returns `Result.failure`, while rethrowing cancellation so the consumer loop itself terminates normally.

```mermaid
sequenceDiagram
    participant Caller as "Caller"
    participant Pub as "ReadingPositionPublisher"
    participant Q as "Channel&lt;Event&gt;"
    participant C as "Consumer"

    Caller->>Pub: flush(bookUrl)
    Pub->>Q: trySend(Event.Flush(bookUrl, def))
    alt Queue still open
        Q-->>C: Event.Flush
        C->>C: outstanding[bookUrl]?.isEmpty()
        C-->>Pub: def.complete(result)
        Pub-->>Caller: Boolean
    else Queue already closed
        Pub-->>Caller: false immediately
    end
```

**Diagram sources**
- [ReadingPositionPublisher.kt:131-160](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L131-L160)

**Section sources**
- [ReadingPositionPublisher.kt:131-183](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L131-L183)

### lastReaderBook tracking

`lastReaderBook` is marked `@Volatile` and written by every public method that targets a book: `publish`, `completeBook`, `closeBook`, and the delegated `flushLastReader`. It is read only by `flushLastReader`, making it safe to touch from arbitrary readers without additional synchronization. Consumers themselves never mutate it, so the value stays stable enough to answer the most recently touched book even though multiple readers can race each other on it.

Callers use `flushLastReader` when the correct book is ambient at the point of asking, and pass the explicit URL to `flush` when the exact book matters. Tests assert the whole observed sequence — writes, refreshes, close, then sync — which confirms that `lastReaderBook` enables the flush shortcut without changing the ordering contract enforced by the queue.

**Section sources**
- [ReadingPositionPublisher.kt:88-91](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L88-L91)
- [ReadingPositionPublisherTest.kt:140-197](file://app/src/test/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisherTest.kt#L140-L197)

### outstanding injuries and the SharedFlow failure path

Injury tracking is intentionally small and unbounded by design:

| Key | Value | Purpose |
| --- | --- | --- |
| `outstanding` | `Map<String, MutableSet<Injury>>` | Per-book set of missing write kinds. |
| `POSITION` | `Injury` enum value | One entry when a position did not reach disk. |
| `COMPLETION` | `Injury` enum value | One entry when a completion did not reach disk. |

Both entries can coexist for the same book, which is the mechanism behind the "a good completion does not repair a page that never landed" behaviour. `hurt(bookUrl, injury)` inserts the set lazily and adds the injury; `healed(bookUrl, injury)` removes the entry and deletes the map slot once the set becomes empty. Because both methods are called only from the consumer coroutine, no lock is needed.

A failed persistence operation marks `Injury.POSITION`, then emits the book URL through `_failures.tryEmit`. A failed completion marks `Injury.COMPLETION` and emits separately. The two emissions mean a collector can observe either kind independently, and a successful later write of that kind heals only the corresponding injury.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> PositionFailed : "store fails"
    Idle --> CompletionFailed : "complete fails"
    PositionFailed --> HasBoth : "later completion also fails"
    CompletionFailed --> HasBoth : "later position also fails"
    PositionFailed --> Clean : "same-kind position succeeds"
    CompletionFailed --> Clean : "same-kind completion succeeds"
    HasBoth --> PositionFailed : "position succeeds"
    HasBoth --> CompletionFailed : "completion succeeds"
    Clean --> Idle
```

**Diagram sources**
- [ReadingPositionPublisher.kt:79-82](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L79-L82)
- [ReadingPositionPublisher.kt:219-233](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L219-L233)

**Section sources**
- [ReadingPositionPublisher.kt:79-82](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L79-L82)
- [ReadingPositionPublisher.kt:219-233](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L219-L233)

### Store and complete internals

`store` calls the injected `retry` helper around the full body: resolving `overrideFor` to derive the status wire name, calling `persist`, healing or injuring, signalling sync, and retrying `refreshFinished`. Retry counts two attempts with 100 ms between them, and treats cancellations as unrecoverable. A failing `refreshFinished` does not undo the write — tests verify the number of `persist` calls stays at one while `refreshFinished` is called twice.

`complete` captures `wrote` so that `latestSync.signal(bookUrl)` only happens when a real state transition occurred. It short-circuits when `overrideFor(bookUrl)` is already `FinishedOverride.FINISHED`, and selects `markFinishedWithReport` when present so the report capture passed from `beginCompletionReport` is delivered at a controlled moment. On failure it marks `Injury.COMPLETION` and emits through `failures`.

```mermaid
flowchart TD
    S(["store(update)"]) --> O["override = overrideFor(bookUrl)"]
    O --> P["persist(update, status.wireName)"]
    P --> Succeeded{"stored?"}
    Succeeded -->|false| Hurt["hurt(bookUrl, POSITION)<br/>_failures.emit(bookUrl)"]
    Succeeded -->|true| HealPos["healed(bookUrl, POSITION)"]
    HealPos --> Sync{"update.signalSync?"}
    Sync -->|yes| Sig["latestSync.signal(bookUrl)"]
    Sync -->|no| Refresh["refreshFinished(bookUrl)"]
    Sig --> Refresh
    Refresh --> Done(["done"])
```

**Diagram sources**
- [ReadingPositionPublisher.kt:184-204](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L184-L204)

**Section sources**
- [ReadingPositionPublisher.kt:184-204](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L184-L204)

### Usage from the reader

The reader builds `PositionUpdate` in `ReaderViewModel` with `bookUrl`, `locatorJson`, `totalProgression`, speed-derived values, `updatedAt = System.currentTimeMillis()`, an optional matching `bookOrbitCfi`, and the current `approximateOpening`, `declinedApproximate`, `declinedBookOrbit`, plus `resumesReading = true`. The surrounding code captures the page moment before suspending so database latency does not distort reading time, and it takes only a candidate whose `context.bookUrl`, `href`, and `locatorJson` match the prepared locator.

`savePlaceNow()` combines `preparePositionAction()` with `flush(bookId)`, and returns `false` whenever flush says the position is not confirmed on disk — this is the path used when an action needs to read the place back. The sync-question path guards the question behind `flush(bookId)` precisely so "keep this device's position" does not offer a page no row holds. Closing the reader calls `afterQueuedWrites { fence.leave(bookId); ... }` so the open-book fence cannot drop before a late page turn persists. Publishing returns a boolean that is compared with `acceptedGeneration` elsewhere to decide whether a retained generation remains valid.

| Method | Reader Path | Intent |
| --- | --- | --- |
| `publish` | Page-turn handling | Enqueue an exact-location persistence request. |
| `completeBook` | Final-page handling | Enqueue a completion request, idempotent when already finished. |
| `closeBook` | Screen close | Enqueue a close that triggers push sync and reading-tracker update. |
| `flush` | `savePlaceNow`, sync-question, retention checks | Confirm all preceding writes are durable. |
| `flushLastReader` | Ambient-book flush | Convenience form targeting the most recent book. |
| `afterQueuedWrites` | Close fence | Keep the fence release behind every accepted page turn. |
| `inOrder` | Restoration | Run an action in the queue after earlier writes. |

**Section sources**
- [ReadingViewModel.kt:772-787](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L772-L787)
- [ReadingViewModel.kt:932-963](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L932-L963)
- [ReadingViewModel.kt:2161-2186](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2161-L2186)
- [ReadingViewModel.kt:3727-3735](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L3727-L3735)

### Cross-reference: PositionSyncWorker

`PositionSyncWorker` is the background destination for the row changes that `ReadingPositionPublisher` writes. It implements `CoroutineWorker` and asks the coordinator for a scope computed from the input data: a `SyncScope.Book(bookUrl, forceLookup = false)` when a book-specific request carries a URL, otherwise `SyncScope.Full`. The `doWork` result is normalised by `completedResult`, which treats `SyncOutcome.continuation` as success, maps both `Failure` and `Partial` outcomes to the reason for failure, retries when `worthRetrying`, and otherwise falls to `Result.failure`.

Two families of enqueue work exist in the companion object. Per-book work comes through `pushBook(context, bookUrl)`, which calls `enqueueBook` with `ExistingWorkPolicy.APPEND_OR_REPLACE` and `expedited = true`. API 31 and later receive `setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)` so WorkManager does not discard a prompt job when quota is unavailable; older devices fall back to ordinary work rather than paying for a foreground notification. Retry work goes through `retryBook` using `KEEP` so existing backoff is preserved. Periodic freshness is registered through `schedulePeriodic`, which enqueues a one-hour periodic unique job with `ExistingPeriodicWorkPolicy.UPDATE` and a connected-network constraint. A bootstrap chain is managed by `continueBootstrap`, which appends another `OneTimeWorkRequest` under a fixed unique name `position-sync-bootstrap`, starts after 15 seconds, and marks the run carrying-on through `KEY_CARRYING_ON`. Only carry-on runs count against the consecutive-cap budget.

| Worker entry | Policy | Network | Retries | Notes |
| --- | --- | --- | --- | --- |
| `pushBook` | `APPEND_OR_REPLACE` | CONNECTED | EXPONENTIAL, 1 minute | Expedited on API 31+ fallback to non-expedited |
| `retryBook` | `KEEP` | CONNECTED | Existing backoff | Preserves original backoff schedule |
| `schedulePeriodic` | `UPDATE` | CONNECTED | Periodic, 1 hour | Freshness keep-alive |
| `continueBootstrap` | `APPEND_OR_REPLACE` | CONNECTED | None (chain guard) | `BOOTSTRAP_SYNC` unique name, 15 second delay |

**Section sources**
- [PositionSyncWorker.kt:25-55](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L25-L55)
- [PositionSyncWorker.kt:56-160](file://app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncWorker.kt#L56-L160)

### LatestPositionSync inside the file

Although part of the same source file, `LatestPositionSync` is worth documenting briefly because it is the direct consumer of the publisher's `latestSync.signal` calls. It maintains a `LinkedHashMap` of book URLs to a small `Pending` holder containing `generation`, `pending`, and `inFlight`. Each `signal` increments the generation, marks the book pending, and sends one conflated wake. `drain` picks the first pending, non-in-flight book, marks it in flight, runs `request(bookUrl)`, then decides whether to remove the book, leave it pending for a newer generation, or re-wake immediately. Failures that are worth retrying remove the book and schedule a retry through `scheduleRetry`; newer generations collapse into a single follow-up so bursts of page turns do not spawn repeated requests.

**Section sources**
- [ReadingPositionPublisher.kt:235-362](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L235-L362)

## Dependency Analysis

The publisher depends on four external collaborators plus coroutines primitives, and is depended upon by the reader, the application container, and the read-aloud subsystem.

```mermaid
graph LR
    ViewModel["ReaderViewModel"] --> Publisher["ReadingPositionPublisher"]
    Activity["ReaderActivity"] --> Publisher
    Container["AppContainer"] --> Publisher
    Checkpoints["ListeningCheckpoints"] --> Publisher
    Publisher --> Persist["persist / Persist callback"]
    Publisher --> Finish["finish state callbacks"]
    Publisher --> Sync["LatestPositionSync"]
    Sync --> Worker["PositionSyncWorker.request"]
    Publisher -.observed by.-> FailFlow["failures SharedFlow"]
```

**Diagram sources**
- [ReadingPositionPublisher.kt:44-53](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L44-L53)
- [ReadingPositionPublisher.kt:235-362](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L235-L362)

The coupling is directional. `ReadingPositionPublisher` does not know about `ReaderViewModel`, `AppContainer`, or `PositionSyncWorker`; those dependencies flow entirely through constructor lambdas and through `latestSync`/`scheduleClose`. This keeps the class testable with synthetic collaborators, as demonstrated by every test helper constructing its own `LatestPositionSync`.

**Section sources**
- [ReadingPositionPublisher.kt:44-53](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L44-L53)
- [AppContainer.kt:1294-1310](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1294-L1310)

## Performance Considerations

`Channel.UNLIMITED` trades bounded memory for guaranteed acceptance: a slow consumer cannot reject page turns, but a long-lived process can accumulate many unresolved flush waits if something stops consuming. This is mitigated by the `finally` drain, which closes the channel and resolves all lingering `Flush` and `Ordered` entries rather than leaving them stranded.

`WRITE_ATTEMPTS` is 2 with a 100 ms delay, so a transient storage error costs at most roughly 100 ms and one extra log before falling through to failure tracking. `WRITE_RETRY_DELAY_MS` applies only between attempted retries, not between the publish and the first attempt. `retry` propagates cancellation directly so cancellation is not swallowed as an application error.

`outstanding` is keyed by book URL and holds only one entry per injury type per book. It grows linearly with concurrent distinct books, and shrinks automatically when a successful write of the matching kind empties the set. The capacity of `_failures` is `extraBufferCapacity = 8`, meaning an uncollected failure stream can hold eight book URLs before subsequent emissions are dropped.

`LatestPositionSync.drain` collapses many rapid signals into one inflight request and wakes again only when a newer generation arrived. A burst of ten page turns while the first request is still in flight therefore results in exactly one initial request, and two total requests once the first settles — the burst collapses onto the next available spot.

`afterQueuedWrites` and `inOrder` both return the channel send result rather than awaiting internally. Callers that require completion must await `inOrder` or use `flush` explicitly. Returning immediately avoids turning a queue send into a blocking hand-off from fast UI threads.

**Section sources**
- [ReadingPositionPublisher.kt:79-91](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L79-L91)
- [ReadingPositionPublisher.kt:234-362](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L234-L362)
- [ReadingPositionPublisherTest.kt:58-87](file://app/src/test/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisherTest.kt#L58-L87)

## Troubleshooting Guide

### A flush waiting behind an unclosed consumer hangs the button

If the publisher scope is cancelled while a `flush` call is still in the queue, the consumer's `finally` block closes the channel and drains remaining entries. A previously queued flush receives `false`, and any flush arriving after closure detects the closed channel through `trySend`'s `isFailure` and returns `false` immediately. The test for this case cancels the publisher scope, then asserts both a previously queued flush and a subsequently created flush return `false`, with the comment noting that waiting forever on a queue nobody reads would hang the button rather than answer it.

Practical symptoms and causes:

| Symptom | Likely cause | Resolution |
| --- | --- | --- |
| The save-position button stalls | Publisher scope cancelled before flush resolved | Ensure the hosting coroutine outlives the final flush; treat `false` as "not saved". |
| A background worker appears stuck | Drain resolved leftovers to `false` instead of `true` | Do not retry `false` results from `flush`; propagate the failure instead. |
| A caller never resumes after `inOrder` | The queue rejected the ordered entry | Catch `CancellationException("No reading position publisher is listening")` and fail the operation. |

### A later completion masks an earlier locator injury

This is expected behaviour, not a bug. The publisher tracks `POSITION` and `COMPLETION` injuries separately, and only healing the same injury removes the corresponding entry. A successful completion clears `COMPLETION` while `POSITION` remains, so `flush("book")` correctly returns `false`. The test titled "a good completion does not repair a page that never landed" asserts exactly this, and its comment states that the book is marked finished but the locator is still missing, which is precisely the position the button would have offered to send.

Conversely, a later successful page turn heals `POSITION` but leaves `COMPLETION` if it had failed, which is what the counterpart test asserts. Callers that need "everything clean" must therefore check `flush(bookUrl)` rather than relying on `publish` returning `true`.

| Observation | Explanation | Action |
| --- | --- | --- |
| `flush` returns `false` after a success | Different injury still outstanding | Inspect failures or repeat the relevant write. |
| `failures` emitted twice for one book | Both injury kinds failed | Handle both kinds of recovery or ask the user which revision to send. |
| `flush` returns `true` after a bad completion | Same-kind write succeeded and healed it | Treat as durable; a later completion of the other kind would still show false. |
| Second `completeBook` does nothing | `overrideFor` is already `FINISHED` | Idempotent by design. |

### A barrier exception does not stop later writes

`ran` swallows ordinary throwables from barriers and routes them to `onError`. The consumer loop continues, so later `publish` and `completeBook` calls still reach storage. Only `CancellationException` is rethrown and treated as a terminal event. If a barrier performs destructive cleanup and throws, later writes proceed without that cleanup — callers should ensure barrier actions have no side effects beyond what must be strictly ordered.

**Section sources**
- [ReadingPositionPublisherTest.kt:200-214](file://app/src/test/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisherTest.kt#L200-L214)
- [ReadingPositionPublisherTest.kt:280-298](file://app/src/test/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisherTest.kt#L280-L298)
- [ReadingPositionPublisherTest.kt:403-430](file://app/src/test/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisherTest.kt#L403-L430)
- [ReadingPositionPublisherTest.kt:472-503](file://app/src/test/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisherTest.kt#L472-L503)
- [ReadingPositionPublisherTest.kt:505-531](file://app/src/test/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisherTest.kt#L505-L531)
- [ReadingPositionPublisher.kt:184-217](file://app/src/main/kotlin/com/chmouel/liseur/sync/ReadingPositionPublisher.kt#L184-L217)

## Conclusion

`ReadingPositionPublisher` isolates reader-position persistence behind an unbounded FIFO channel consumed by one coroutine, so every write, completion, close, barrier, flush answer, and ordered action executes in the order received. That ordering is what allows completion and recency writes to precede continuation selection, what lets a fence drop only after pages already enqueued have persisted, and what makes an ordered status choice indistinguishable from a page turn to anything observing the same timeline.

Injuries are recorded per book and per write kind so that a successful completion cannot erase a missing locator, and a successful locator cannot erase a missing completion. The `failures` SharedFlow surfaces each book once per failing write kind, and `flush` answers from inside the consumer so it is immune to the same race that a parallel collection faces. Finally, the consumer's `finally` drain ensures no flush or ordered wait survives scope cancellation, so shutdown leaves every caller with a definitive `false` or failure result rather than a permanent suspension.