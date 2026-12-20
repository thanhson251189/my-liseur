# Troubleshooting & Advanced Usage

<cite>
**Referenced Files in This Document**
- [LiseurDatabase.kt](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt)
- [MigrationTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt)
- [ReaderViewModel.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt)
- [PageTranslation.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt)
- [TranslatedPages.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/TranslatedPages.kt)
- [ReaderScreen.kt](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt)
- [0011-annotation-sync.md](file://docs/adr/0011-annotation-sync.md)
- [0031-the-readers-chrome-is-painted-on-the-page.md](file://docs/adr/0031-the-readers-chrome-is-painted-on-the-page.md)
- [0045-translated-pages-save-coarse-positions.md](file://docs/adr/0045-translated-pages-save-coarse-positions.md)
- [0052-read-aloud-finds-its-place-in-long-elements.md](file://docs/adr/0052-read-aloud-finds-its-place-in-long-elements.md)
- [0071-backups-carry-books-and-reading-sessions.md](file://docs/adr/0071-backups-carry-books-and-reading-sessions.md)
- [0078-google-drive-sync.md](file://docs/adr/0078-google-drive-sync.md)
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
9. [Advanced Usage](#advanced-usage)
10. [Conclusion](#conclusion)

## Introduction

This guide helps readers and developers diagnose the most common reading problems in Liseur without changing code first. It groups symptoms such as slow reading, reader chrome flicker, missing annotations, sync not flushing, blank translation results, read-aloud drift, library browsing problems, and backup restore failures into actionable diagnostic steps and fixes.

Each symptom includes:

- Likely causes.
- Logcat filters for Android Studio or `adb`.
- Data checks against Room schemas.
- Known limitations that can look like bugs.
- Where the responsible design is recorded in an architectural decision record.

The project keeps a large set of generated schema JSON files under `app/schemas`, plus manual migration classes and a replay test. That makes database version mismatches one of the most common root causes of silent failures during upgrades. The latest main database currently declares version `91` and several automatic migrations, but many older migrations are still defined manually.

**Section sources**
- [LiseurDatabase.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L1-L60)
- [MigrationTest.kt:1-35](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L1-L35)

## Project Structure

The troubleshooting surface spans four areas:

| Area | Primary responsibility | Relevant troubleshooting target |
|---|---|---|
| Reader UI and state | Page rendering, selection, search, and read-aloud controls | Chrome flicker, search cap, read-aloud drift |
| Translation pipeline | Sentence lookup, page swap injection, session-local cache | Blank translations and swapped text |
| Sync layer | Annotation revision sequences, outbound fingerprints, server delta feed | Annotations not appearing and sync stalls |
| Data layer | Room databases, schema export, explicit migrations | Restore failures, migration crashes, data loss after update |

```mermaid
graph TB
    Reader["Reader UI<br/>ReaderScreen"] --> ViewModel["ReaderViewModel"]
    ViewModel --> Search["Search with bounded hits"]
    ViewModel --> Annotations["Annotation operations"]
    Reader --> PageTranslator["PageTranslation"]
    PageTranslator --> Swaps["PageSwap map per resource"]
    Swaps --> TranslatedPages["TranslatedPages JavaScript bridge"]
    Annotations --> Database["LiseurDatabase<br/>Room v91"]
    TranslatedPages --> Database
    Database --> MigrationTest["Migration replay test"]
```

**Diagram sources**
- [ReaderScreen.kt:144-1871](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L144-L1871)
- [ReaderViewModel.kt:3000-3075](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L3000-L3075)
- [PageTranslation.kt:56-316](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L56-L316)
- [TranslatedPages.kt:172-342](file://app/src/main/kotlin/com/chmouel/liseur/reader/TranslatedPages.kt#L172-L342)
- [LiseurDatabase.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L1-L60)
- [MigrationTest.kt:20-40](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L20-L40)

## Core Components

### Main database

`LiseurDatabase` is the primary Room source of truth for books, progress, annotations, sessions, remote servers, vocabulary, and book-orbit state. Its declaration combines entities, version `91`, exported schema generation, and both automatic migrations and `object : Migration(...)` blocks.

Two practical facts matter for troubleshooting:

1. `exportSchema = true` produces numbered JSON files for every known database. If those files do not describe the running schema, Room may silently fail when the app opens them at startup.
2. Automatic migrations cover recent versions, while earlier versions require explicit migrations. A manually added column must match every compatible path.

**Section sources**
- [LiseurDatabase.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L1-L60)
- [LiseurDatabase.kt:110-170](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L110-L170)

### Annotation synchronization

Annotation sync is different from position sync because annotations change. The design records a fingerprint of the content being sent alongside the pending request bytes so the same network work can be idempotently retried.

Important behavioral constraints include:

- The server sequence number moves forward; revision numbers can restart after tombstone sweep.
- Reconciliation happens before new writes so a deleted annotation does not reappear as a create.
- Conflicts resolve with the server winning.
- Each batch size is halved on a whole-refusal until a single item identifies the bad row.

This is why “annotations not appearing” must be checked as a reconciliation problem before it is checked as a display problem.

**Section sources**
- [0011-annotation-sync.md:1-120](file://docs/adr/0011-annotation-sync.md#L1-L120)

### Reader search

Search is limited to avoid building unbounded result lists or long-running pagination flows. When the hit list reaches the constant, it is truncated and marked as such. A publication without a search service reports a failure rather than presenting empty results.

**Section sources**
- [ReaderViewModel.kt:3000-3075](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L3000-L3075)

### Page translation swaps

A translated page does not rewrite the EPUB. Instead, a sentence-to-translation mapping is published into a `PageSwap` map keyed by resource URL. The WebView receives the applied range and redraws only that sentence. When reading stops, the original text node is restored.

Because this is runtime page state, translations do not survive a normal process kill unless explicitly saved, and the underlying book position must still use the book's own locator, not translated words.

**Section sources**
- [PageTranslation.kt:56-316](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L56-L316)
- [TranslatedPages.kt:172-342](file://app/src/main/kotlin/com/chmouel/liseur/reader/TranslatedPages.kt#L172-L342)
- [0045-translated-pages-save-coarse-positions.md:1-63](file://docs/adr/0045-translated-pages-save-coarse-positions.md#L1-L63)

## Architecture Overview

The reading flow has two related render graphs:

1. **Compose graph:** state collected from view models flows through the reader screen into navigation and overlay components.
2. **WebView graph:** a navigator owns the page DOM, and translation, read aloud, page positioning, and selected ranges talk across the Java–JavaScript boundary.

A failure in either graph can look like a display issue. Compose errors usually show up as missing overlays or state reset. JavaScript bridge calls can return `null` when the page has already been replaced by another navigator.

```mermaid
sequenceDiagram
    participant User as "Reader"
    participant Screen as "ReaderScreen"
    participant ViewModel as "ReaderViewModel"
    participant Translator as "PageTranslation"
    participant WebView as "Navigator WebView"
    participant DB as "Room Database"

    User->>Screen: Open book
    Screen->>ViewModel: Initialize reading state
    ViewModel->>DB: Load progress and metadata
    User->>Translator: Enable page translation
    Translator->>Translator: Build href-based swap map
    Translator-->>WebView: Inject applied sentence spans
    User->>WebView: Scroll
    WebView-->>Translator: Tell which sentences are visible
    Translator->>DB: Persist coarse positions only
```

**Diagram sources**
- [ReaderScreen.kt:1871-2198](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L1871-L2198)
- [ReaderViewModel.kt:3000-3075](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L3000-L3075)
- [PageTranslation.kt:241-341](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L241-L341)
- [TranslatedPages.kt:179-236](file://app/src/main/kotlin/com/chmouel/liseur/reader/TranslatedPages.kt#L179-L236)

## Detailed Component Analysis

### Search limit logic

The search loop collects locator pages from the publication iterator and replaces the current result state on each page. Once the hit list reaches `MAX_SEARCH_HITS`, it shortens the list and returns a completion state with `truncated = true`. After the loop ends normally, it returns the collected locators. The `finally` block always closes the iterator.

```mermaid
flowchart TD
    Start(["Start search"]) --> Empty{"Query empty?"}
    Empty -->|Yes| Idle["Show idle state"]
    Empty -->|No| Service{"Publication supports search?"}
    Service -->|No| Failure["Show search failure"]
    Service -->|Yes| Collect["Iterate searchable pages"]
    Collect --> More{"More locator pages?"}
    More -->|No| Done["Show collected results"]
    More -->|Yes| Append["Append locators"]
    Append --> Cap{"Reached 500 hits?"}
    Cap -->|Yes| Truncated["Return truncated results"]
    Cap -->|No| Collect
```

**Diagram sources**
- [ReaderViewModel.kt:3000-3075](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L3000-L3075)

**Section sources**
- [ReaderViewModel.kt:3000-3075](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L3000-L3075)

### Read-aloud placement logic

Read aloud places itself inside the page using Readium's content iterator. Each utterance is associated with the CSS selector of its enclosing block element. A chapter built from one large element can therefore hold thousands of sentences under one selector.

Two fixed searches cause the most visible drift:

| Search | Limit today | Effect of crossing it |
|---|---:|---|
| Prefetch restart search | 200 sentences | No window is kept after a miss, so repeated seeks can become quadratic |
| Start search from page or selection | 80 steps | Starting past the limit falls back to the element start |

The fix keeps each search within the element where the voice is speaking and remembers a miss for that element instead of restarting the whole walk.

**Section sources**
- [0052-read-aloud-finds-its-place-in-long-elements.md:1-136](file://docs/adr/0052-read-aloud-finds-its-place-in-long-elements.md#L1-L136)

## Dependency Analysis

The most direct dependency chain for the common symptoms is:

| Symptom | Primary component | Backing component | Likely next check |
|---|---|---|---|
| Slow reading | ReaderViewModel iteration and page layout | Navigator and text renderer | Profiler trace around page load |
| Reader chrome flicker | Color scheme installation | Activity theme, dialog windows, loading indicator | Theme color tests and activity setup |
| Annotations missing | Annotation reconciliation pass | Room `annotation_sync` table, server `seq` | Pending requests, fingerprints, and account identity |
| Sync not flushing | Book-scoped sync coordinator | Account-wide outbox and cursor | Full account-wide settle and pull phases |
| Translation blanks | PageSwap map or service response | Saved translation cache and session storage | Sentence key, language settings, and session lifetime |
| Read-aloud drift | Utterance prefetch and navigator step | PublicationUtteranceCursor locator | Element selector and sentence tokenizer agreement |
| Library not browsing | Catalog browser or local folder watcher | Server credentials and OPDS parser | Network log and catalog capability |
| Backup restore fail | ZIP reader and restore preview | Database versions, file sizes, credential decryption | Restore error string and migration compatibility |

```mermaid
graph LR
    Problem["User symptom"] --> Reader["Reader layer"]
    Problem --> Translate["Translation layer"]
    Problem --> Sync["Sync layer"]
    Problem --> Data["Data layer"]
    Reader --> VM["ReaderViewModel"]
    Reader --> SWAP["PageTranslation / PageSwap"]
    Translate --> PAGE["TranslatedPages"]
    Sync --> ANNO["AnnotationSync"]
    Data --> ROOM["LiseurDatabase Room v91"]
    Data --> MIGRATE["Manual and auto migrations"]
```

**Diagram sources**
- [ReaderViewModel.kt:3000-3075](file://app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L3000-L3075)
- [PageTranslation.kt:241-341](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L241-L341)
- [0011-annotation-sync.md:80-140](file://docs/adr/0011-annotation-sync.md#L80-L140)
- [LiseurDatabase.kt:1-60](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L1-L60)

## Performance Considerations

Slow reading rarely has one measurable cause. Before changing limits, measure what actually blocks:

| Layer | What to profile | Why it matters |
|---|---|---|
| App launch | CPU Profile over a cold open | Startup scans books and initializes caches |
| Reader open | GPU Render and Layout Inspector | First-page composition dominates perceived speed |
| Large EPUB | Memory Analyzer heap snapshot after loading five chapters | Page images and decoded SVGs often dominate memory |
| Annotation push | Systrace or perfetto with SQLite, OkHttp, and Coroutines | Batch reduction can hide lock contention |
| Read aloud | Timeline around prefetch + TTS synthesis | Network latency should not be reported as reader lag |
| Long element playback | Call tree between start, seek, and synthesis | Quadratic retry becomes obvious as repeated stack walks |

A useful rule is to separate three measurements:

1. **First frame time** – how long the reader waits before showing a page.
2. **Frame drop rate** – whether interaction freezes after scroll.
3. **Background work** – whether sync, indexing, or pretranslation is running during reading.

Avoid lowering defaults such as the search hit cap until the profiler shows search itself is the problem. A capped but fast search is usually better than an unlimited slow search.

## Troubleshooting Guide

### Symptom: Reading performance feels slow

Likely causes include:

- Rebuild of thumbnails, covers, or series index on first launch.
- Large embedded fonts or images.
- Synchronous background scanning triggered by a newly watched folder.
- Pretranslation or vocabulary indexing running on the UI thread.
- A very long `<p>` or `<div>` that forces expensive reflow on every scroll.
- A WebView page whose text or injected script is unusually large.

Diagnostic steps:

1. Use Android Studio **Profile** → **CPU**. Record a cold open followed by opening one large chapter. Look for heavy work on the main thread or long JNI transitions into Readium, JavaScript, or font layout.
2. Check **GPU Rendering > On-screen animation**: persistent frames longer than 16 ms indicate jank during normal scrolling.
3. Inspect the heap after opening the worst book. Look for large byte arrays, decoded bitmaps, or a very large text buffer attached to one page.
4. Confirm no background scan is active by temporarily removing a watched external folder from Library Settings, then reopening the same book.
5. Disable translation and read aloud briefly to confirm whether they add noticeable overhead to ordinary scrolling.

Fixes:

- Close the reader before starting backup, restore, or full-library rescan.
- Avoid enabling global pretranslation on the largest books.
- Prefer a device or emulator with an unlocked CPU governor when measuring performance.
- Compare a small test EPUB with the same format to decide whether the slowdown comes from data volume or rendering strategy.

Known limitation: some PDF-style EPUBs and scanned pages are inherently heavier to layout. The right answer is sometimes fewer simultaneous pages, smaller images, or a different reading mode.

### Symptom: Reader chrome flickers

Likely causes:

- Page color and app theme disagree while the reader loads.
- Dynamic wallpaper accent changes hue before the page theme arrives.
- Bottom sheet status bar icons were painted once and never updated when the sheet changed colors.
- Reading color scheme computed with null page data while waiting for preferences.

Diagnosis:

1. Reproduce with dynamic color turned off to distinguish wallpaper accent behavior from page-color behavior.
2. Check the loading spinner and error screen separately: the loading indicator uses the app accent before the page exists.
3. Record a layout trace while changing the reading theme from a bottom sheet.
4. Compare the exact page lightness against the expected Material surface and ink pairings.

Fixes grounded in the architecture:

- Treat the page as the activity color source once the reader is ready.
- Resolve dark/light accent choices from the page, not the app.
- Keep the loading indicator on the app side until there is a real page to compare against.
- Update bottom sheet system-bar icons from inside the sheet window, not only at activity creation.

Relevant behavior is described in ADR 31, including the exception for the loading indicator and the contrast reasoning for e-ink and sepia pages.

**Section sources**
- [0031-the-readers-chrome-is-painted-on-the-page.md:1-200](file://docs/adr/0031-the-readers-chrome-is-painted-on-the-page.md#L1-L200)

### Symptom: Annotations do not appear

Likely causes:

- Annotation sync has not completed the reconcile-then-push order.
- A pending request was lost and never confirmed.
- The mark was locally edited again while in flight.
- The server returned `404` because the work alias is stale.
- The mark was rejected for a shape the client refuses.
- The annotation was created only on this device and has not reached a sync pass yet.

Diagnosis:

1. Verify the annotation row exists in the `annotations` table.
2. Verify the corresponding `annotation_sync` row exists, is not permanently refused, and has a usable sequence.
3. Confirm that the connected account is still the account the sync started for.
4. Check whether a stale work ID needs re-resolution before any request can be built.
5. Check whether the server’s retention policy already removed the mark’s tombstone.

Fixes grounded in the protocol:

- Reopen the book’s book sync to retrigger a full account-wide reconcile and pull.
- Let the reader edit the conflicting mark so its fingerprint changes and the request is retried.
- Do not treat an unrecognised refusal reason as automatically repairable.
- Allow the position sync to repair a renamed or split work before retrying annotation queries.

Note that annotation sync runs under the existing position-sync pass. Disabling or stopping position sync can also stop outgoing annotation work.

**Section sources**
- [0011-annotation-sync.md:1-120](file://docs/adr/0011-annotation-sync.md#L1-L120)

### Symptom: Sync does not flush

Likely causes:

- The sync is account-wide, not truly book-scoped. Closing a book triggers a run but does not narrow the settle, pull, or cursor phases.
- The outstanding request is still awaiting server confirmation.
- The delta feed cursor cannot advance because one unread record is not applicable to this device.
- A book repeatedly fails its reconciliation predicate and consumes the allowance.
- Drive sync or lisezr-sync committed only one half of its two-database transaction.

Diagnosis:

1. For liseur-sync: inspect the `annotation_sync`, position, and session rows for the account rather than only one book.
2. Check whether `acked_fingerprint` or `contentFp` matches what was sent.
3. Check batch refusal reasons and whether batch size was already reduced to one.
4. For Google Drive sync, check both `liseur.db` and `drive_sync.db` transactions to see whether delivery was ACKed without recording published state.
5. Confirm that the account identity has not changed mid-pass.

Fixes grounded in the design:

- Allow the current account-wide pass to complete before assuming success.
- Leave permanently invalid items recorded with their fingerprint so they are skipped instead of retried forever.
- For Drive sync, prefer crash recovery over deleting peer state, because `acked_revision` and `sent_json.vfp` must stay consistent across restarts.

**Section sources**
- [0011-annotation-sync.md:120-282](file://docs/adr/0011-annotation-sync.md#L120-L282)
- [0078-google-drive-sync.md:1-200](file://docs/adr/0078-google-drive-sync.md#L1-L200)

### Symptom: Translation returns blank

Likely causes:

- The sentence selector is present but no translation was saved under that sentence key.
- The wrong source or destination language is selected.
- The page is outside a saved translation session.
- Whole-book translation was never enabled or finished.
- The backing service answered successfully with an empty body.
- Local translations were cleared while the server copy remains.

Diagnosis:

1. Confirm that the page has an active translator and that the book is not fixed-layout.
2. Check whether the sentence selector appears in the page swap map.
3. Check saved translations for the current book and selected languages.
4. Check whether the whole-book translation task exists and is completed.
5. Compare local and account copies when the phone is offline versus online.
6. Inspect service logs for failed payloads.

Fixes grounded in the model:

- Restart the translation session rather than relying on a killed WebView.
- Save positions using the book's `href`, progression, and selector, not translated text.
- Remember that BookOrbit CFI is intentionally omitted while the page is translated.
- Clear translated text deliberately when the setting is cleared; the choice also reaches the account where implemented.

**Section sources**
- [PageTranslation.kt:241-341](file://app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L241-L341)
- [TranslatedPages.kt:172-342](file://app/src/main/kotlin/com/chmouel/liseur/reader/TranslatedPages.kt#L172-L342)
- [0045-translated-pages-save-coarse-positions.md:1-63](file://docs/adr/0045-translated-pages-save-coarse-positions.md#L1-L63)

### Symptom: Read aloud drifts out of sync with text

Likely causes:

- The chapter is one large element containing more than 80 or 200 sentences.
- The navigator starts further down than the prefetch window expects.
- Locator precision changed between tokenizer and navigator expectations.
- Voice synthesis is blocking later prefetch work.
- The requested selection is in an element that could not be located.

Diagnosis:

1. Open the reader in developer logging and look for “could not find the selection.”
2. Measure time between `start`, first sentence seek, and next-fetch.
3. Compare the sentence found by a plain cursor against the sentence found by stepping a paused navigator.
4. Test an ordinary paragraph-per-chapter book to confirm the drift is element-specific.
5. Record the call tree of `UtterancePrefetcher.restartFrom` and `ReadAloudPlayback.start`.

Fixes grounded in ADR 52:

- Seek within the element using locator equality instead of counting blindly.
- Remember a miss per element while the voice stays in it.
- Guard malformed one-element books with a hard ceiling.
- Find the target in a plain text cursor first, then step the navigator exactly the required number of times.
- Keep fallback bounded search only when the strict check does not agree.

**Section sources**
- [0052-read-aloud-finds-its-place-in-long-elements.md:1-136](file://docs/adr/0052-read-aloud-finds-its-place-in-long-elements.md#L1-L136)

### Symptom: Library does not browse a server or catalog

Likely causes:

- Credentials expired or token revoked.
- Remote provider requires OPDS authentication that is not available.
- The selected server kind does not support the feature used.
- A certificate or network permission problem.
- Local folder access lost after storage grant revocation.
- Server returned an unsupported catalog format.

Diagnosis:

1. Select the smallest supported catalog and compare behavior.
2. Test anonymous browsing if the server supports it.
3. Confirm whether discovery works but detail download does not.
4. Check whether the server reports `DELETE` permission when the book list looks correct but removal fails.
5. Inspect the network log for HTTP status codes before assuming parsing is broken.

Known constraint: server capabilities vary widely, so the client cannot assume cover formats, search, deletion, or bookmark endpoints exist just because the server appears.

### Symptom: Backup restore fails

Likely causes:

- ZIP cannot be opened due to permissions or partial download.
- Version header is newer than the running app understands.
- Backup is larger than allowed.
- Credential section cannot be decrypted.
- Internal structure is corrupted.
- Restore completed partially because one category failed.
- A newer application schema cannot be migrated from the saved database snapshot.

Diagnosis:

1. Identify the exact failure string shown by restore: invalid file, unsupported version, too large, storage preparation, credential error, or partial restore.
2. Verify ZIP integrity by opening it with another tool.
3. Try restoring settings-only mode if accounts or encrypted credentials fail.
4. Confirm both devices run versions that can read the target backup.
5. If the app crashed during upgrade, inspect Room schema versions and the last migration executed.

Restore semantics that matter:

- Settings replace the current values.
- Missing custom fonts are added; installed fonts are kept.
- Marks are added but existing marks are preserved.
- Position updates replace matching book positions.
- Sessions merge rather than discard existing entries.
- Recaps and translations add missing entries for books already in the library.

If restore succeeds only partially, review the summary instead of assuming nothing worked.

**Section sources**
- [0071-backups-carry-books-and-reading-sessions.md](file://docs/adr/0071-backups-carry-books-and-reading-sessions.md)

## Advanced Usage

### Profile the reader effectively

Use this ordered approach rather than collecting traces randomly:

1. Freeze background tasks. Pause read aloud, translations, and sync.
2. Record a CPU profile during cold open and first chapter load.
3. Switch to Layout inspector during first paint and initial scroll.
4. Add a synthetic large EPUB only after confirming the problem exists on real user data.
5. Take a heap snapshot after closing and reopening the worst book.
6. Compare the same device with translation disabled.
7. Repeat with read aloud paused, since synthesis adds I/O and network pressure.

Important profiler tips:

- Include `com.chmouel.liseur`, JavaScript engine, font manager, SQLite, and networking.
- Distinguish one-time initialization cost from sustained per-page cost.
- Treat a long startup as separate from scroll jank.
- Do not interpret a hot native method as necessarily a bug; it may simply be unavoidable image or font processing.

### Extend a provider safely

When adding or adapting a provider, keep these rules:

- Treat every incoming field as potentially hostile.
- Reject unsupported fields before inserting them into Room.
- Keep provider-specific serialization away from Android UI types.
- Provide a unique stable key so duplicates can be detected.
- Test parsing failures independently of successful parsing.
- Test empty documents, unexpected nesting, and truncated responses.
- Do not trust server timestamps alone for ordering if the server provides a durable sequence.
- Add a unit test that verifies one malformed payload.

For sync-enabled providers, remember that mutations need an explicit audit trail. Append-only state is easier to reconcile than editable state, so editable providers must store enough evidence to retry the exact same operation.

### Debug Room migrations

Migration debugging benefits from treating the migration class as production code:

1. Identify the running schema version from the app database and from the schema directory.
2. Compare the newest `*.json` against the latest `@Database(version = ...)` value.
3. Run `MigrationTest` first; it replays all tracked releases.
4. Add a failing integration case before fixing a complex manual migration.
5. Never assume a `CREATE TABLE IF NOT EXISTS` is enough when columns or indexes also change.
6. Backfill deterministically when defaulting sparse columns.
7. Drop and recreate indexes instead of leaving old indexes beside new ones.
8. For tables used by sync, verify fingerprint columns remain stable across retries.
9. If a column was added with `NOT NULL DEFAULT`, ensure every older code path still sees valid values after downgrade protection.

Known coverage gap:

The test comment explains that twelve exported schemas had not been opened again until the replay test existed. A migration that drops or renames a live column is exactly the bug discovered in an upgrade on a real device rather than in a fresh test database. New manual migrations should therefore be verified by creating an old database, adding sample rows, running migrations, and asserting the final content.

**Section sources**
- [MigrationTest.kt:1-35](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L1-L35)
- [MigrationTest.kt:36-80](file://app/src/test/kotlin/com/chmouel/liseur/data/db/MigrationTest.kt#L36-L80)
- [LiseurDatabase.kt:110-170](file://app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L110-L170)

## Conclusion

Most Liseur symptoms have one shared property: they are easier to diagnose by asking which layer produced the failure. Slow reading belongs to the reader graph, missing annotations to the fingerprint sequence, blank translations to the sentence-key map, read-aloud drift to element boundaries, and restore failures to schema or ZIP validation.

Before changing a default, collect:

- A reproduction book or catalog entry.
- A logcat trace covering the transition from request to visible result.
- The Room schema version and last successful migration.
- Whether the problem appears offline and online.
- Whether it affects one book type or the whole library.

Then choose the narrower fix. Raising a cap rarely improves throughput; bounding it protects the reader. Rewriting a display widget rarely fixes a sync protocol bug; reconciling the pending and acknowledged fingerprints does. And a migration that passes a fresh database but loses a user's position is a regression even when no test originally saw it.