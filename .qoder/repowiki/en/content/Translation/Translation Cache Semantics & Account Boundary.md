# Translation Cache Semantics & Account Boundary

<cite>
**Referenced Files in This Document**
- [SavedTranslations.kt](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt)
- [AppContainer.kt](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt)
- [TranslationCacheDatabase schema v6.json](file://app/schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/6.json)
- [ADR-0045](file://docs/adr/0045-translated-pages-save-coarse-positions.md)
- [ADR-0046](file://docs/adr/0046-translated-sentences-are-kept-on-the-phone.md)
- [ADR-0048](file://docs/adr/0048-page-translation-stays-on-for-the-book.md)
- [ADR-0050](file://docs/adr/0050-clearing-translations-reaches-the-account.md)
- [ADR-0062](file://docs/adr/0062-gradium-through-the-speech-server.md)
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
This document defines the translation cache data contract and its ownership rules. It describes every persistent row shape stored by `TranslationCacheDatabase`, how entries are keyed, when they survive or disappear across accounts, and what remains after translations are dropped. The central question is boundary: which translations belong to the device and therefore outlive account changes, and which records describe a particular remote account and must move with it.

## Project Structure
The translation subsystem lives under `com.chmouel.liseur.translate`. The persisted contract is defined by the Room database declaration and DAOs in the source file for that package; the schema versions live under the application schemas directory. The database is created once during app startup and exposed through the application container so readers and translators can read and write sentence results without sharing a single large reader instance.

```mermaid
graph TB
    AC["AppContainer<br/>builds TranslationCacheDatabase"]
    DB["TranslationCacheDatabase<br/>translations.db"]
    ST["SavedTranslations<br/>fencing, trimming, sweep"]
    DS["translated_sentences"]
    PM["page_translation_modes"]
    SS["translation_sync_state"]
    RK["translation_rekey_moves"]
    AC["translation_account_clears"]
    KT["kept_translations"]
    KF["kept_failures"]

    AC --> DB
    DB --> DS
    DB --> PM
    DB --> SS
    DB --> RK
    DB --> AC
    DB --> KT
    DB --> KF
    ST --> DB
```

**Diagram sources**
- [AppContainer.kt:235-247](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L235-L247)
- [SavedTranslations.kt:200-275](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L200-L275)

**Section sources**
- [AppContainer.kt:235-247](file://app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L235-L247)
- [SavedTranslations.kt:200-275](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L200-L275)

## Core Components
`TranslationCacheDatabase` version 6 is a separate Room database named `translations.db`. It is intentionally excluded from backups because the backup rules name only `liseur.db`; translated text is thus an app-private local cache that can be rebuilt.

Persistent entities are:
| Entity | Table | Purpose | Primary key | Notable columns |
|---|---|---|---|---|
| `TranslatedSentence` | `translated_sentences` | Page-sentence translation cache | `book_url`, `key` | `translation`, `used_at`, `saved_at` |
| `PageTranslationModeRow` | `page_translation_modes` | Per-book translation choice | `book_url` | `source`, `target`, `updated_at` |
| `TranslationSyncState` | `translation_sync_state` | Cross-device push/pull progress | `peer_id`, `book_url` | `work_id`, `pushed_saved_at`, `pushed_rowid`, `pull_cursor` |
| `TranslationRekeyMove` | `translation_rekey_moves` | Old-to-new peer-key migration copy | `from_key`, `to_key` | — |
| `TranslationAccountClear` | `translation_account_clears` | Clear still owed to a remote account | `peer_id`, `work_id` | `generation` |
| `KeptTranslation` | `kept_translations` | Whole-book translation job record | `book_url` | `identity`, `generation`, totals, state, timestamps, fingerprint |
| `KeptFailure` | `kept_failures` | Keys that failed inside a kept book | `book_url`, `key` | Foreign key on `kept_translations.book_url` |

The `key` column on `translated_sentences` is not arbitrary text. Its documentation states it is the SHA-256 of the service, model, languages, context, and sentence being translated. That means a different prompt, model, target language, or source sentence produces a different cache line; only identical inputs share a cached answer.

`saved_at` separates local saves from remotely pulled rows. A locally produced translation receives a monotonic save stamp; a row first learned from a peer keeps `saved_at = 0`, so it is never pushed back and is treated as remote-originated even when physically stored here. This detail matters for ADR-0050, where clearing account-owned content must distinguish phone-created lines from lines owned by the connected account.

**Section sources**
- [SavedTranslations.kt:20-65](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L20-L65)
- [SavedTranslations.kt:315-370](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L315-L370)
- [TranslationCacheDatabase schema v6.json:1-95](file://app/schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/6.json#L1-L95)
- [TranslationCacheDatabase schema v6.json:125-200](file://app/schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/6.json#L125-L200)
- [TranslationCacheDatabase schema v6.json:200-347](file://app/schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/6.json#L200-L347)

## Architecture Overview
A reader page does not keep translations in memory forever. Under ADR-0045, in-page translation walks the same utterance cursor used by read aloud and replaces sentences as they arrive. ADR-0045 originally kept those results for one session, but ADR-0046 persisted them in `translations.db`.

Ownership has three levels:
1. **Device scope.** Sentences keyed by local book URL and input hash belong to this phone. They remain when the remote lisezr-sync account disconnects. A book removed from the library sweeps both its sentences and peer watermarks together.
2. **Book preference scope.** `page_translation_modes` remembers the two selected languages per local book URL. ADR-0048 explains that leaving the reader does not disable translation until `Stop` runs; reopening resumes from where the book opened once layout settles.
3. **Account scope.** `translation_sync_state`, `translation_rekey_moves`, and `translation_account_clears` are keyed by `peer_id` (the connected account or server peer). ADR-0050 requires that a clear recorded by the reader also reaches the account; the pending request is `translation_account_clears`, which is moved or dropped when the account rekeys or disconnects.

```mermaid
stateDiagram-v2
    [*] --> Reading
    Reading --> Translating : "Start page translation"
    Translating --> Cached : "Sentence saved in translated_sentences"
    Cached --> Reading : "Reader moves on"
    Reading --> Stopped : "Translator Stop"
    Stopped --> Reading : "Page restored"
    Reading --> Clearing : "Clear button"
    Clearing --> Cleared : "Deleted cache + owed account clears"
    Cleared --> Reading : "Next translation rebuilds cache"
```

[No sources needed since this diagram shows conceptual workflow, not actual code structure]

## Detailed Component Analysis

### Row Shapes Stored by `TranslationCacheDatabase`
The table below summarizes every row shape plus its practical semantics for readers and support tasks.

| Table | Row identity | What survives what | Why it exists |
|---|---|---|---|
| `translated_sentences` | (`book_url`, `key`) | Account disconnects, app restarts, process death | Device-scoped cache for page sentences |
| `page_translation_modes` | `book_url` | Account disconnects and Clear | Book-level translation toggle and language pair |
| `translation_sync_state` | `peer_id`, `book_url` | Disconnects and forget-peers calls | Where one remote peer stopped pushing or pulling |
| `translation_rekey_moves` | `from_key`, `to_key` | Until the next rename of the same source key | Protects copies during an uncommitted rekey |
| `translation_account_clears` | `peer_id`, `work_id` | Account disconnects, settle, or forgetPeers | Pending deletion of cache owned by that account |
| `kept_translations` | `book_url` | Account disconnects unless explicitly removed | Whole-book translation job tracking |
| `kept_failures` | `book_url`, `key` | Parent row deletion cascade | Retry surface for finished or paused books |

**Section sources**
- [SavedTranslations.kt:20-65](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L20-L65)
- [SavedTranslations.kt:200-275](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L200-L275)
- [SavedTranslations.kt:370-520](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L370-L520)
- [TranslationCacheDatabase schema v6.json:1-347](file://app/schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/6.json#L1-L347)

### How a Reader Looks Up During a Render Pass
Each rendered sentence carries enough original-text information for a position to resolve later, while the visible result comes from the cache.

```mermaid
sequenceDiagram
    participant Reader as "Reader render pass"
    participant Cache as "SavedTranslations"
    participant Dao as "TranslatedSentenceDao"
    participant DB as "translations.db"

    Reader->>Cache: "forBook(bookUrl)"
    Cache-->>Reader: "PageTranslationCache handle"
    Reader->>Cache: "lookup(rawKey, generation)"
    Cache->>Dao: "find(bookUrl, hash(rawKey))"
    Dao->>DB: "SELECT translation ... WHERE book_url AND key"
    DB-->>Dao: "cached translation or null"
    Dao-->>Cache: "option"
    Cache-->>Reader: "cached translation or miss"
    Note over Cache,DB: "Lookups do not take the write lock"
```

The DAO query filters on both `book_url` and the hashed `key`, so a stale entry from another book cannot leak into a different reader. The `generation` parameter guards kept translations against interruption caused by settings, eviction, or clearing while a book was open.

For batch passes, `scanLookups` hashes all raw keys and performs one index-aware lookup instead of one query per sentence, then cross-checks failures before claiming a miss.

**Section sources**
- [SavedTranslations.kt:557-620](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L557-L620)
- [SavedTranslations.kt:620-660](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L620-L660)
- [SavedTranslations.kt:75-120](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L75-L120)

### Sample Rows
These rows illustrate the shapes. Column names match the schema declarations.

**`translated_sentences`**
| book_url | key | translation | used_at | saved_at |
|---|---|---|---|---|
| `library:///.../chapter-3.epub` | `<SHA-256>` | `"The light reached the edge."` | `1734000005000` | `1734000010000` |
| `library:///.../chapter-3.epub` | `<different-SHA-256>` | Empty placeholder returned while waiting | `1734000005500` | `1734000010500` |
| `library:///.../chapter-3.epub` | `<SHA-256-of-remote-copy>` | `"La lumière atteignit le bord."` | `1734000011000` | `0` |

The third row has `saved_at = 0` because it was first received from a peer. It may be evicted by trim like any other, but it is never pushed back.

**`page_translation_modes`**
| book_url | source | target | updated_at |
|---|---|---|---|
| `library:///.../novel.epub` | `fr` | `en` | `1734000020000` |

**`translation_account_clears`**
| peer_id | work_id | generation |
|---|---|---|
| `sync-peer-7` | `work-a9b3` | `1` |
| `sync-peer-7` | `` | `2` |

An empty `work_id` means “every work.” Both rows can coexist: the global clear answers for all works, including the specific one above.

**`translation_sync_state`**
| peer_id | book_url | work_id | pushed_saved_at | pushed_rowid | pull_cursor |
|---|---|---|---|---|---|
| `sync-peer-7` | `library:///.../novel.epub` | `work-a9b3` | `1734000010000` | `42` | `cursor-x` |

**`kept_translations`**
| book_url | source | target | identity | generation | total | done | failed | state | reason | started_at | updated_at | fingerprint |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| `library:///.../novel.epub` | `fr` | `en` | `<service-model-language-hash>` | `7` | `2000` | `2000` | `0` | `done` | null | `1734000050000` | `1734000120000` | `aabb` |

**Section sources**
- [SavedTranslations.kt:20-65](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L20-L65)
- [SavedTranslations.kt:315-370](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L315-L370)
- [SavedTranslations.kt:370-440](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L370-L440)
- [SavedTranslations.kt:440-520](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L440-L520)
- [TranslationCacheDatabase schema v6.json:1-347](file://app/schemas/com.chmouel.liseur.translate.TranslationCacheDatabase/6.json#L1-L347)

### Read Path When the Cache Misses
```mermaid
flowchart TD
    Start(["Render sentence"]) --> Hash["Hash request with service, model, languages, context, sentence"]
    Hash --> Check{"`translated_sentences` has matching<br/>`book_url` and `key`?"}
    Check -->|Yes| ReturnCached["Return cached translation and touch `used_at`"]
    Check -->|No| AskService["Ask translation provider"]
    AskService --> Success{"Provider answered?"}
    Success -->|Yes| Save["Save new row with monotonic `saved_at`"]
    Save --> Trim{"At or above caps?"}
    Success -->|No| MarkFailed["Record failure key for book"]
    MarkFailed --> End(["Show fallback"])
    Trim -->|Yes| DropOldest["Drop oldest by `used_at`, then `rowid`"]
    DropOldest --> End
    Trim -->|No| End
    ReturnCached --> End
```

**Section sources**
- [SavedTranslations.kt:620-740](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L620-L740)
- [SavedTranslations.kt:940-1000](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L940-L1000)

### ADR-0045: Coarse Positions After Translation Drops
ADR-0045 is important for recovery after a translation row disappears. When translation is enabled, positions must not quote injected translated words. The decision records only:
- `href`
- progression
- the element’s CSS selector

It deliberately omits quoted text and any exact anchor computed from translated nodes. Consequently, a coarse position continues to select the correct element after reload or reflow even if the corresponding `translated_sentences` row was evicted. The trade-off is reduced precision: the reader lands on the right paragraph rather than the exact sentence.

```mermaid
flowchart TD
    Start(["Save position during translated reading"]) --> NoQuotedText["Do not include translated excerpt"]
    NoQuotedText --> RecordSelectors["Record href, progression, CSS selector"]
    RecordSelectors --> SkipBookOrbit["Skip BookOrbit CFI computation"]
    SkipBookOrbit --> RestoreOnStop["Restore page text from JavaScript original on Stop"]
    RestoreOnStop --> UsefulLater["Selector still resolves on another device or reload"]
```

**Section sources**
- [ADR-0045:1-63](file://docs/adr/0045-translated-pages-save-coarse-positions.md#L1-L63)

### ADR-0046 and ADR-0062: Device-Scoped Surviving Data
ADR-0046 persists translated sentences outside `liseur.db` and explicitly marks them as non-backup material. The surviving pieces after any account clearance are:
- `translated_sentences` rows for local book URLs
- `page_translation_modes` rows
- `kept_translations` and `kept_failures` for whole-book jobs
- Peer bookkeeping only while its `peer_id` still belongs to the connected account

ADR-0062 discusses a speech provider implementation detail. It does not change translation persistence, but it confirms that some services have their own host-based behavior without adding another independent persistent user object to the translation cache. Device translations therefore continue to count toward the same cache cap described in ADR-0046, regardless of whether a network provider or a device provider supplied the text.

**Section sources**
- [ADR-0046:1-49](file://docs/adr/0046-translated-sentences-are-kept-on-the-phone.md#L1-L49)
- [ADR-0062:1-70](file://docs/adr/0062-gradium-through-the-speech-server.md#L1-L70)

### ADR-0048: “Keep Translation for This Book” vs Global Clear
“Keep translation for this book” records one `page_translation_modes` row per local book URL. It contains no translated text, only:
- optional `source`
- required `target`
- `updated_at` timestamp

Global Clear removes `translated_sentences` and associated peer sync cache rows, but preserves these mode rows. The distinction exists because a user may want a book to resume translating automatically after restarting, yet still reject stale or expensive cached pages.

When translation starts again, it begins from the current layout position once the opening restore completes and the page stops changing. A short bar appears when automatic translation could not start because layout never settled or the reader already started something else.

**Section sources**
- [ADR-0048:1-53](file://docs/adr/0048-page-translation-stays-on-for-the-book.md#L1-L53)
- [SavedTranslations.kt:200-235](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L200-L235)

### ADR-0050: Account-Purged Ownership
A clear can be triggered in several UI locations, but only the data contract matters here. When a clear touches the account, `RequestAccountClears` inserts or bumps one row in `translation_account_clears`:
| Column | Meaning |
|---|---|
| `peer_id` | Connected account peer |
| `work_id` | Work-specific clear, or empty string for every work |
| `generation` | Incremented each time the same request is repeated |

The transaction also advances the local “cleared” fence and records mark-ahead watermarks so a concurrent pull cannot repopulate what the reader just asked the account to drop. ADR-0050 requires that:
- A success or a `404 / work-not-found` answer settles the row.
- Other `404`s or failures keep it.
- An old server offering neither route drops the request silently instead of marking the account as missing translation support.
- While outstanding, the pass skips every covered work.
- Rekey copies the row to the new peer id; disconnect drops anything left behind.

```mermaid
classDiagram
    class TranslationAccountClear {
        +string peerId
        +string workId
        +long generation
        +everyWork() bool
    }
    class TranslationSyncState {
        +string peerId
        +string bookUrl
        +string workId
        +long pushedSavedAt
        +long pushedRowid
        +string pullCursor
    }
    class SavedTranslations {
        +requestAccountClears(clears, bookUrl)
        +clear(accountClears)
        +clearBook(bookUrl, accountClears)
        +settleClear(clear)
        +owedClears(peerId) List
    }
    SavedTranslations --> TranslationAccountClear : "creates, bumps, settles"
    SavedTranslations --> TranslationSyncState : "advances watermark before clear"
```

**Diagram sources**
- [SavedTranslations.kt:370-440](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L370-L440)
- [SavedTranslations.kt:857-980](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L857-L980)

**Section sources**
- [ADR-0050:1-93](file://docs/adr/0050-clearing-translations-reaches-the-account.md#L1-L93)
- [SavedTranslations.kt:400-440](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L400-L440)
- [SavedTranslations.kt:857-980](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L857-L980)

### SQL-Style Patterns Used Internally
These queries map to the public DAO methods rather than calling raw SQLite directly from callers. Use them mentally when diagnosing the database.

**Look up one cached sentence**
```sql
SELECT translation
FROM translated_sentences
WHERE book_url = ?
  AND `key` = ?;
```

**Scan many keys without per-row contention**
```sql
SELECT `key`, translation
FROM translated_sentences
WHERE book_url = ?
  AND `key` IN (?, ?, ...);
```

**Purge a single book’s cache**
```sql
DELETE FROM translated_sentences
WHERE book_url = ?;
```

**Purge an entire local cache while keeping translation modes**
```sql
DELETE FROM translated_sentences;
```

**Purge everything, including peer sync cursors, without touching `page_translation_modes`**
```sql
DELETE FROM translated_sentences;
DELETE FROM translation_sync_state;
```

**Advance a watermark past the last locally saved row**
```sql
SELECT rowid AS rowId, `key`, translation, saved_at AS savedAt
FROM translated_sentences
WHERE book_url = ?
  AND saved_at > 0
  AND (saved_at > ? OR (saved_at = ? AND rowid > ?))
ORDER BY saved_at, rowid
LIMIT ?;
```

**Trim by least recently read**
```sql
DELETE FROM translated_sentences
WHERE rowid IN (
  SELECT rowid
  FROM translated_sentences
  ORDER BY used_at, rowid
  LIMIT ?
);
```

**Find sentences whose book no longer exists in the library**
```sql
SELECT DISTINCT t.book_url
FROM translated_sentences t
LEFT JOIN kept_translations k ON k.book_url = t.book_url;
```

A full sweep compares library membership with this set plus modes, sync state, kept records, and active epoch handles.

**Section sources**
- [SavedTranslations.kt:75-120](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L75-L120)
- [SavedTranslations.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L120-L200)
- [SavedTranslations.kt:980-1070](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L980-L1070)

## Dependency Analysis
```mermaid
graph LR
    ST["SavedTranslations"]
    DAO1["TranslatedSentenceDao"]
    DAO2["PageTranslationModeDao"]
    DAO3["TranslationSyncStateDao"]
    DAO4["TranslationRekeyMoveDao"]
    DAO5["TranslationAccountClearDao"]
    DAO6["KeptTranslationDao"]
    ROOM["TranslationCacheDatabase"]
    FILE["translations.db"]

    ST --> DAO1
    ST --> DAO2
    ST --> DAO3
    ST --> DAO4
    ST --> DAO5
    ST --> DAO6
    ROOM --> DAO1
    ROOM --> DAO2
    ROOM --> DAO3
    ROOM --> DAO4
    ROOM --> DAO5
    ROOM --> DAO6
    ROOM --> FILE
```

**Diagram sources**
- [SavedTranslations.kt:200-275](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L200-L275)

Cohesion is high around `SavedTranslations`, which owns fencing, save stamps, trimming, sweeping, peer accounting, and clear requests. Coupling to Room is isolated through DAO interfaces, so tests can provide fake implementations. External coupling appears only through:
- a function returning currently present book URLs
- a file-size provider
- a monotonic clock
- the shared application scope

**Section sources**
- [SavedTranslations.kt:520-610](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L520-L610)

## Performance Considerations
The cache avoids two common failure modes: bloat and accidental cross-account refill.

- **Sentence cap.** At most 50,000 sentences are retained. Trimming uses `used_at` as the first eviction signal and `rowid` as the tiebreaker.
- **Character budget.** Approximately 20 million characters are checked roughly once per 100 saves, so heavy pages do not trigger a sum on every insert.
- **Write path cost.** Reads bypass the global mutex. Only inserts, updates, clears, sweep, and trim contend on `writes`.
- **Timestamp monotonicity.** `saved_at` is derived from the greater of the clock, the existing `maxSavedAt`, and the highest server watermark. This prevents a slow sync from overwriting a newer local save with an older server watermark.
- **Selective clearing.** `clearBook` removes sentences and peer bookkeeping for one URL without disturbing another book’s mode row. `forgetPeer` removes peer bookkeeping globally but leaves `translated_sentences`, because sentences are device cache.
- **Session fallback.** If the primary cache misses, the request goes to the translator and the resulting row falls subject to the same caps. A page that arrives late after a clear or library removal is rejected by the ticket check, so an expired pull cursor cannot hide behind an offline reply.
- **Sweep triggers.** Sweep runs at start and after committed library changes. It collects mode rows, sync state, kept records, and epochs in one lock section, so an incomplete removal never loses a sentence while its book disappears.
- **Export scale.** `exportPage` paginates on `key` and visits 100 rows at a time, avoiding a single large `WHERE book_url = ?` join that would load thousands of long text blobs into memory.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

**Symptom: a translation looks wrong after switching servers**
Check the `key` column. It includes the service, model, language codes, context, and sentence. Changing a server address, provider, or prompt changes the hash, producing a normal miss rather than serving the wrong previous answer. If the same logical sentence returns a cached answer after a service upgrade, verify that `TranslationPrompt.VERSION` or equivalent service identity changed, so previous rows are not mistaken for compatible output.

**Symptom: a cached sentence belongs to another account**
Local `translated_sentences` survive account disconnects, but a remote pull is allowed only if its ticket has not been invalidated by a clear or book removal. Inspect `translation_sync_state.pull_cursor` and confirm that `translation_account_clears` contains no pending row for the affected `peer_id` and `work_id`. A cleared row should have disappeared after the server answered; otherwise run another sync pass.

**Symptom: clearing Settings Translation does not remove expected rows**
`page_translation_modes` is preserved intentionally. Verify the difference:
```sql
SELECT COUNT(*) FROM translated_sentences;
SELECT COUNT(*) FROM page_translation_modes;
SELECT COUNT(*) FROM translation_sync_state;
```
If you want modes gone too, remove the corresponding books first, or delete the mode rows directly using the `book_url`.

**Symptom: whole-book translation report disagrees with the database**
Compare `kept_translations.state` and counters with the number of matching cache rows:
```sql
SELECT state, total, done, failed
FROM kept_translations
WHERE book_url = ?;

SELECT COUNT(*)
FROM translated_sentences
WHERE book_url = ?
  AND key NOT IN (SELECT `key` FROM kept_failures);
```
A `failed` counter indicates keys present in `kept_failures`. A `paused` job should show a reason.

**Symptom: corruption suspected in exports**
Use the export helpers rather than dumping the whole file raw. `visitExportRows` iterates by `key` and `visitExportFailures` iterates failures separately; each step reads 100 rows. For a quick sanity check:
```sql
SELECT COUNT(*) FROM translated_sentences;
SELECT SUM(LENGTH(translation)) FROM translated_sentences;
SELECT COUNT(*) FROM kept_failures;
SELECT MIN(key), MAX(key) FROM translated_sentences;
```
Unexpectedly equal keys for two different sentences mean a key generator or prompt changed, while duplicated keys with different text usually mean the same SHA-256 collision point must be resolved by invalidating or regenerating input identity, not by deleting cache rows alone.

**Diagnosis workflow**
1. Confirm the caller passed the correct local `book_url` and hashed `key`.
2. Check `saved_at = 0` rows for account-originated content.
3. Compare `translation_sync_state.pushed_saved_at` with `max(saved_at)` for the book.
4. Scan `translation_account_clears` for the connecting peer.
5. Re-read the book’s mode row only if translation did not restart automatically.
6. Export one page boundary at a time instead of loading all rows into one list.

**Section sources**
- [SavedTranslations.kt:75-120](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L75-L120)
- [SavedTranslations.kt:1060-1120](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L1060-L1120)
- [SavedTranslations.kt:1260-1310](file://app/src/main/kotlin/com/chmouel/liseur/translate/SavedTranslations.kt#L1260-L1310)

## Conclusion
The translation cache contract separates three scopes cleanly. Local sentences and book preferences survive account changes and can be trimmed without losing a reader’s choice to translate. Remote sync state and pending account clears travel with the connecting peer and are dropped or carried when that peer is renamed or disconnected. `page_translation_modes` implements ADR-0048 without inflating cache size, and ADR-0045 guarantees that positions remain recoverable even after their translated text is gone, because they never quote translated words. The clearest correctness rule is ownership: a clear recorded alongside the transaction must advance fences and update account-clear state before allowing new pulls, so a reader who clears never has stale remote content returned after a retry.