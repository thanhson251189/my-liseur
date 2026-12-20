# Tokenizer (Chinese→IDs, IDs→Vietnamese)

<cite>
**Referenced Files in This Document**
- [MoxhiTokenizer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt)
- [MoxhiTokenizerTest.kt](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizerTest.kt)
- [MoxhiConfig.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiConfig.kt)
- [MoxhiModelFiles.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt)
- [MoxhiModelStore.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt)
- [MoxhiOnnxTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt)
- [MoxhiTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt)
- [moxhimt.md](file://docs/fork/moxhimt.md)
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

`MoxhiTokenizer` is a SentencePiece-compatible tokenizer that implements **both directions** required by every MoxhiMT model: Chinese text to token IDs (`encode`) and token IDs back to Vietnamese text (`decode`). The model itself never reads characters directly — it consumes sequences of integers — so this tokenizer sits between the UI and the ONNX inference pipeline. It is implemented as a single internal Kotlin class with two public methods plus a factory method `fromTokenizerJson`, and its behavior is validated by unit tests against synthetic vocabularies.

The tokenizer ships alongside four downloadable model families (`MOXHI60`, `MOXHI30`, `HACHIMI30`, `HACHIMI60`), all sharing one 24k joint vocabulary but differing in graph topology (merged vs. split) and precision (FP32/FP16/int8). Understanding this tokenizer is essential because it determines exactly which bytes survive decoding of rare CJK characters, whether output is capped at 512 positions, and where the EOS marker lands relative to the decoder's generation loop.

[No sources needed since this section provides general project orientation]

## Project Structure

The tokenizer lives inside the `mymoxhimt` package, co-located with everything else that drives on-device translation: configuration parsing, model file discovery, download/verification, ONNX execution, beam search, glossary handling, and polish steps.

```mermaid
graph TB
    subgraph "Tokenizer Layer"
        MT["MoxhiTokenizer<br/>encode / decode / fromTokenizerJson"]
    end

    subgraph "Model Metadata"
        CFG["MoxhiConfig<br/>config.json numbers"]
        MFILES["MoxhiModelFiles<br/>filesFor / encoderOf / tokenizerOf"]
        MSTORE["MoxhiModelStore<br/>download / verify / open"]
    end

    subgraph "Inference"
        TRANS["MoxhiOnnxTranslator<br/>encode + run + decode"]
        BEAM["MoxhiBeamSearch"]
        SERVICE["MoxhiTranslationService<br/>openTranslator / translate"]
    end

    TEST["MoxhiTokenizerTest"]

    TEST --> MT
    SERVICE --> MT
    SERVICE --> CFG
    SERVICE --> MFILES
    MSTORE --> MFILES
    TRANS --> MT
    TRANS --> BEAM
```

**Diagram sources**
- [MoxhiTokenizer.kt:1-165](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L1-L165)
- [MoxhiConfig.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiConfig.kt#L1-L39)
- [MoxhiModelFiles.kt:1-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L1-L216)
- [MoxhiModelStore.kt:1-379](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L1-L379)
- [MoxhiOnnxTranslator.kt:1-363](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L1-L363)
- [MoxhiTranslationService.kt:475-510](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L475-L510)

**Section sources**
- [moxhimt.md:1-60](file://docs/fork/moxhimt.md#L1-L60)

## Core Components

`MoxhiTokenizer` encapsulates the full bilingual conversion contract. Its public surface is minimal:

| Member | Signature | Purpose |
|---|---|---|
| `encode` | `(text: String, addEos: Boolean = true): List<Int>` | Normalizes → whitespace splits → metaspace prepends → greedy BPE → out-of-vocabulary fallback → optional EOS. |
| `decode` | `(ids: List<Int>): String` | Stops at EOS, drops `<pad>`/`<s>`, maps `<unk>` to empty (replaces with U+FFFD), reassembles `<0x..>` fragments into UTF-8, converts `▁` to space, trims one leading space. |
| `fromTokenizerJson` | `(json: String): MoxhiTokenizer` | Parses `tokenizer.json` (`vocab` + `merges`, plus `unk_token`/`byte_fallback`); throws if `</s>` or the unk token are missing. |

Internal state built once at construction:

| Field | Type | Meaning |
|---|---|---|
| `ranks` | `Map<Pair<String, String>, Int>` | Merge table mapping adjacent symbol pairs to their rank; `index` is the rank (lowest first). |
| `idToToken` | `Map<Int, String>` | Reverse lookup used by `decode`; also yields the unk token name. |
| `unkToken` | `String` | Parsed from `unk_token` or default `<unk>`. |

The constructor also accepts `eosId`, `unkId`, and `byteFallback` (default `true`). The two companion constants are `METASPACE = "▁"` and `WHITESPACE = Regex("\\s+")`.

**Section sources**
- [MoxhiTokenizer.kt:1-165](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L1-L165)

## Architecture Overview

At runtime the tokenizer is loaded, parsed, and threaded into an `MoxhiOnnxTranslator` instance that owns the encoder and decoder sessions. The service that callers use (`MoxhiTranslationService.openTranslator`) performs the exact sequence described below.

```mermaid
sequenceDiagram
    participant Caller as "Caller"
    participant Service as "MoxhiTranslationService"
    participant Store as "MoxhiModelStore"
    participant Files as "MoxhiModelFiles"
    participant Tok as "MoxhiTokenizer"
    participant Trans as "MoxhiOnnxTranslator"
    participant Config as "MoxhiConfig"

    Caller->>Service: openTranslator(set)
    Service->>Store: file(tokenizerOf(set))
    Store-->>Service: File("tokenizer.json")
    Service->>Tok: fromTokenizerJson(text)
    Tok->>Tok: parse vocab + merges + unk_token + byte_fallback
    Tok-->>Service: MoxhiTokenizer
    Service->>Store: file(configOf(set))
    Store-->>Service: File("config.json")
    Service->>Config: fromJson(text)
    Config-->>Service: MoxhiConfig
    Service->>Files: trimMetaOf(set)
    Files-->>Service: File? (only HACHIMI60)
    Service->>Trans: open(encoderFile, decoderFile, tokenizer, config, keepIds, beamWidth, setLabel)
    Trans-->>Service: MoxhiOnnxTranslator
```

**Diagram sources**
- [MoxhiTranslationService.kt:475-510](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L475-L510)
- [MoxhiTokenizer.kt:115-165](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L115-L165)
- [MoxhiConfig.kt:25-39](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiConfig.kt#L25-L39)
- [MoxhiModelFiles.kt:170-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L170-L200)

## Detailed Component Analysis

### Encode Pipeline: Chinese → IDs

The `encode` method performs five ordered stages, matching the order documented in the reference tokenizer description.

```mermaid
flowchart TD
    Start(["encode(text, addEos)"]) --> NFKC["Normalizer.normalize(text, NFKC)<br/>fullwidth punctuation → halfwidth"]
    NFKC --> Split["normalized.split(WHITESPACE)"]
    Split --> Filter{"token is non-empty?"}
    Filter -->|No| Filter
    Filter -->|Yes| Prep["prepend METASPACE '▁'"]
    Prep --> BPE["bpe(word)"]
    BPE --> Lookup{"piece in vocab?"}
    Lookup -->|Yes| Push["push piece id"]
    Lookup -->|No & byteFallback| Bytes["push <0xXX> for each UTF-8 byte"]
    Lookup -->|No & no byteFallback| Unk["push unkId"]
    Push --> Loop{"more pieces?"}
    Bytes --> Loop
    Unk --> Loop
    Loop -->|Yes| BPE
    Loop -->|No| AddEOS{"addEos?"}
    AddEOS -->|Yes| EOS["append eosId"]
    AddEOS -->|No| Return(["return ids"])
    EOS --> Return
```

**Diagram sources**
- [MoxhiTokenizer.kt:40-56](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L40-L56)
- [MoxhiTokenizer.kt:88-137](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L88-L137)

#### Stage 1 — NFKC normalization

All input is passed through Java's `Normalizer` with form `NFKC`. This is a deliberate approximation of the precompiled normalizer embedded in the original tokenizer: it converts full-width forms used in Chinese novels (for example `，`) into their ASCII equivalents (` ,`), ensuring the downstream tokenizer sees exactly what the author's reference tokenizer would have seen.

#### Stage 2 — Whitespace splitting + metaspace prepending

The normalized string is split on `\s+`. Empty tokens are filtered out, then for each remaining word a metaspace character `▁` is prepended before passing into BPE. This follows the standard SentencePiece convention where `▁` marks the beginning of a token boundary. Because `split` already consumed separators, the resulting tokens are pure content segments plus the leading `▁`.

#### Stage 3 — Greedy BPE merging over the merges table

`bpe` walks the codepoint-by-codepoint boundary of the prefix string, placing each atomic character into a `symbols` list. For each codepoint it checks whether the character alone exists in `vocab`; if not and `byteFallback` is enabled, it emits one `<0xNN>` token per UTF-8 byte; otherwise it emits the unknown token. Then, while more than one symbol remains, it scans all adjacent pairs looking up their rank in `ranks`, selects the lowest-ranked pair, replaces every non-overlapping occurrence of that pair with the merged string, and repeats until no further merge exists. Ranks come from the index at which each merge appeared in `merges`, so lower indices (added earlier during training) win — exactly the "lowest rank first" rule stated in the reference.

Note that this implementation always attempts the global lowest-rank merge in each pass rather than scanning left-to-right for the first match, which produces deterministic results consistent with the reference for these inputs.

#### Stage 4 — Out-of-vocabulary handling

If `byteFallback` is true (the default), a codepoint not found in `vocab` is decomposed into its UTF-8 bytes and emitted as individual `<0xXX>` tokens. If disabled, the whole codepoint becomes a single unknown token (`unkId`). This matters for real-world correctness: a rare CJK character such as `猫` has no explicit entry in a 24k vocabulary, so without byte fallback it would silently vanish on decode. With byte fallback the byte sequence is preserved explicitly so the reverse path can reconstruct it.

#### Stage 5 — Appending `</s>`

Finally, when `addEos` is `true` (the default), `eosId` is appended to the ID list. The reference post-processor adds no beginning-of-sentence marker, so only the end-of-sentence marker appears in the sequence. Calls that feed a passage into `jointSource` pass `addEos = false` because the passage already ends with EOS.

#### Example: mixed Chinese and English sentence

A sentence like "你好 世界" yields the metaspace-prefixed tokens `▁你`, `好`, `▁世`, `界`, and after BPE merging of the `世`+`界` pair followed by any `▁`+`你` pair, plus the trailing EOS identifier. The test suite asserts the exact integer sequence for a small hand-built vocabulary and verifies the merge ordering.

**Section sources**
- [MoxhiTokenizer.kt:36-56](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L36-L56)
- [MoxhiTokenizer.kt:88-137](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L88-L137)
- [MoxhiTokenizerTest.kt:1-77](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizerTest.kt#L1-L77)

### Decode Pipeline: IDs → Vietnamese Text

The `decode` method reverses encode with very specific rules about which IDs to drop and how to reassemble byte fragments.

```mermaid
flowchart TD
    Start(["decode(ids)"]) --> Init["StringBuilder + ByteArrayOutputStream"]
    Init --> Loop{"next id"}
    Loop -->|ID == eosId| Break(["flushBytes() and trim leading space"])
    Loop -->|ID present| Get["idToToken[id]"]
    Loop -->|ID absent| Skip["skip this id"]
    Get --> ByteCheck{"piece matches <0x..> format?"}
    ByteCheck -->|Yes| WriteByte["write byte to buffer"]
    ByteCheck -->|No| Special{"piece is '<pad>' or '<s>'?"}
    Special -->|Yes| Next(["continue loop"])
    Special -->|No| Unknown{"piece == unkToken?"}
    Unknown -->|Yes| FlushUnk["flushBytes() then append U+FFFD"]
    Unknown -->|No| ReplaceMeta["flushBytes() then append piece with '▁' replaced by ' '"]
    WriteByte --> Loop
    FlushUnk --> Loop
    ReplaceMeta --> Loop
    Next --> Loop
    Break --> Trim(["out.toString().removePrefix(' ')"])
    Trim --> End(["return result"])
```

**Diagram sources**
- [MoxhiTokenizer.kt:58-86](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L58-L86)
- [MoxhiTokenizer.kt:152-160](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L152-L160)

Key behaviors:

1. **Stop at `</s>`** — the loop terminates immediately when it encounters `eosId`; any trailing IDs beyond EOS are ignored.
2. **Drop `<pad>` and `<s>`** — these special tokens contribute nothing to the output text.
3. **Map `<unk>` to U+FFFD** — the replacement character signals "something was here but could not be represented", rather than producing an invisible empty span. When called with `byteFallback = false`, the unknown token renders as this glyph instead of disappearing entirely.
4. **Reconstruct fragmented UTF-8 bytes** — any piece matching the `<0xNN>` pattern is converted back to its numeric value via `byteValue`, which requires exactly six characters (`<0x` + two hex digits + `>`), and written to a byte buffer until the next real token. Once a real token arrives (or the stream ends), `flushBytes` decodes the accumulated bytes as UTF-8 and appends them to the output. This recovers the original bytes of out-of-vocabulary CJK characters.
5. **Convert `▁` to space and trim exactly one leading space** — `▁` characters are replaced with ordinary spaces during output. Because SentencePiece prepends `▁` to the very first token of every encoded segment, a leading space inevitably appears at the front of the decoded string, so a single-space prefix removal normalizes it.

#### Example: dropping padding and reassembling bytes

Given IDs `[pad(0), metaspace-you(5), eos(2), good(6)]`, decode stops at EOS and produces `你好`, discarding both the leading pad and the intervening eos. Given `[metaspace-you, e7-byte(11), 8c-byte(12), ab-byte(13)]`, it flushes the accumulated bytes and reconstructs `猫`.

#### Example: stripping the leading space

After flushing all byte fragments and appending the last real token, the method calls `removePrefix(" ")` on the final string. This removes precisely one leading space — the artifact of the first token's metaspace prefix — leaving the rest of internal spacing intact.

**Section sources**
- [MoxhiTokenizer.kt:58-86](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L58-L86)
- [MoxhiTokenizerTest.kt:38-53](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizerTest.kt#L38-L53)

### Loading config.json and tokenizer.json

Two JSON artifacts describe a model family, and they are loaded together when constructing a translator session.

| Artifact | Parser | Loaded By |
|---|---|---|
| `config.json` | `MoxhiConfig.fromJson` | `MoxhiTranslationService.openTranslator`, reading `MoxhiModelFiles.configOf(set)` |
| `tokenizer.json` | `MoxhiTokenizer.fromTokenizerJson` | `MoxhiTranslationService.openTranslator`, reading `MoxhiModelFiles.tokenizerOf(set)` |

`MoxhiConfig.fromJson` reads a handful of numeric fields from `config.json` with safe defaults: `pad_token_id` (fallback 0), `bos_token_id` (1), `eos_token_id` (2), `decoder_start_token_id` (pad), `decoder_layers` (2), `decoder_attention_heads` (8), `d_model` (448), `max_position_embeddings` (512), and `decoder_vocab_size` falling back to `vocab_size` (24000). It exposes a derived `headDim` getter equal to `dModel / decoderHeads`.

`MoxhiTokenizer.fromTokenizerJson` parses the nested `model` object: iterates `model.vocab` keys into a `Map<String, Int>`, builds the `merges` array by accepting either a JSON array of two strings or a space-delimited string (splitting on the first space), reads `unk_token` defaulting to `<unk>`, looks up `</s>` and the unk token by name (throwing `IllegalArgumentException` if either is absent), and reads `byte_fallback` defaulting to `true`. Note that `unkId` must exist in vocab or construction fails — unlike the runtime path, which tolerates missing lookups at token time.

The tokenizer files themselves are discovered through `MoxhiModelFiles`, which defines per-set file lists keyed by role rather than filename. The crucial detail for the QT family is that `MoxhiModelSet.HACHIMI60` pulls `tokenizer.json` from the `MOXHI60` repo (`yennguyen45/moxhimt-60-web`) even though `set.repo` points to `DungxND/HachimiMT-60-QT-ONNX`. This works because the two repos share a SentencePiece vocabulary that is byte-identical — the fork documents the exact SHA256 and size of the shared file, and both sets pin to it.

For `HACHIMI60` there is an additional file, `fp16/trim_meta.json`, which carries the `keep_ids` table reversing the trimmed output logit columns back into full vocabulary IDs. `MoxhiOnnxTranslator.keepIdsFrom` reads this array and passes it down so the decoder's partial logit vectors can be indexed correctly.

**Section sources**
- [MoxhiConfig.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiConfig.kt#L1-L39)
- [MoxhiTokenizer.kt:115-165](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L115-L165)
- [MoxhiModelFiles.kt:22-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L22-L200)
- [MoxhiOnnxTranslator.kt:285-291](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L285-L291)
- [MoxhiTranslationService.kt:482-496](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L482-L496)

### Output Length Cap at 512 Tokens with Trailing `</s>`

Two distinct boundaries enforce the length cap:

1. **Input-side bound:** `MoxhiOnnxTranslator.boundToPositions` returns the first `maxPositions - 1` IDs and appends `eosId` when the encoded sequence exceeds `maxPositionEmbeddings` (512 by default from `config.json`). This ensures the source side never spills past the encoder's learned position window.
2. **Output-side bound:** the decoding loop in `run` advances while `steps < maxNewTokens`, whose default is `DEFAULT_MAX_NEW_TOKENS = 128`. Combined with the input cap, the generated side is bounded independently.

The EOS marker is placed at the end of the encoded source by `encode(addEos = true)`; `boundToPositions` preserves it as part of the last element when cutting. Inside the decoder loop, generation stops as soon as any hypothesis finishes, and for `beamWidth == 1` (plain greedy) it breaks on the very first finished hypothesis rather than letting the width-based counter drive termination. Because greedy mode never triggers the "finished hypotheses reached beam width" exit, the EOS-terminated stop is the effective terminator.

The combined effect for a caller is predictable: long input passages are truncated to at most 511 source tokens plus EOS, and the decoded Vietnamese answer stops at the first EOS produced by the decoder — which means the output sequence is guaranteed to end at `</s>`, and nothing beyond it influences the decoded string.

**Section sources**
- [MoxhiOnnxTranslator.kt:125-137](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L125-L137)
- [MoxhiOnnxTranslator.kt:280-300](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L280-L300)
- [MoxhiTokenizer.kt:36-56](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L36-L56)

### Round-Trip Guarantee Verified Against the Author's Reference

The documentation in `docs/fork/moxhimt.md` states that the tokenizer has been compared against the author's own tokenizer on real files, with bit-exact agreement across four sample sentences including ones containing mixed English. This verification is the practical guarantee that the three stages above — NFKC approximation, metaspace prepending, and greedy BPE over the exact merge table — reproduce the canonical tokenizer output.

The unit tests provide concrete, self-contained verification surfaces: encoding `"你好 世界"` under a hand-built vocabulary and merge set, confirming that `<0xE7><0x8C><0xAB>` round-trips from the rare character `猫` back into that character, and confirming that blank-only input encodes to exactly `[eosId]`. The `fromTokenizerJson` round trip exercises both array-style and string-style merge entries. Together these cover the full forward and reverse paths under representative inputs.

**Section sources**
- [moxhimt.md:60-90](file://docs/fork/moxhimt.md#L60-L90)
- [MoxhiTokenizerTest.kt:1-77](file://app/src/test/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizerTest.kt#L1-L77)

### Cross-Reference: moxhimt-inference Consumer

The tokenized IDs produced by `MoxhiTokenizer.encode` are consumed by `MoxhiOnnxTranslator.translate`, which chains `boundToPositions` → optional `jointSource(context, passage)` → `run` → `MoxhiContext.tail(decode(...), parts)`. The `MoxhiContext` helper performs the context-window joining and sentence-splitting logic: it encodes preceding sentences without EOS, budgets `maxPositionEmbeddings - passage.size - RESERVE` positions, and validates that the decoder's output splits into the expected number of parts. If the split count mismatches, the framework falls back to translating the sentence alone, logging through the `moxhi-run` logcat tag.

This is the consumer relationship referenced in the objective: `MoxhiTokenizer` knows nothing about batching, context windows, beams, or ONNX sessions — it simply converts text to IDs and back — while the translator and context modules consume those IDs and apply the positional, caching, and splitting policies.

**Section sources**
- [MoxhiOnnxTranslator.kt:110-180](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L110-L180)
- [MoxhiOnnxTranslator.kt:280-340](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L280-L340)

### Difference Between Merged-Graph and Split-Graph Families

Tokenizer behavior is identical across families, but the surrounding model graphs differ, and the tokenizer participates indirectly through the ID values it produces.

| Family | Graph style | Decoder inputs | Logit width | EOS location in logits |
|---|---|---|---|---|
| `MOXHI60`, `MOXHI30`, `HACHIMI30` | **Merged** (transformers.js style) | `use_cache_branch` flag + `past_key_values.*` placeholders | Full vocabulary (`config.vocabSize`) | `config.eosId` directly |
| `HACHIMI60` (QT) | **Split** | Plain `decoder_input_ids` + encoder hidden states, no cache branch | Trimmed `keepIds.length()` (5,951 columns) | Column index of `eosId` inside `keep_ids` |

For merged graphs the decoder's logit rows are already indexed by real token IDs, so `logitsWidth = config.vocabSize` and `outputEosId = config.eosId`. For split graphs `keepIds` is non-null, shrinking `logitsWidth` to the trimmed column count and deriving `outputEosId` as the index of `config.eosId` within `keepIds` (with a `require` that EOS is present at index 2). A critical asymmetry noted in the comments: `keepIds` trims only the **output** side — the decoder's input embeddings remain the full vocabulary, so step prefixes feed real token IDs and the lookup `keepIds?.get(it) ?: it` safely returns unmodified IDs for the merged case.

The tokenizer itself is unaware of this distinction; it operates purely on token strings and IDs provided by `tokenizer.json`. The difference surfaces in `MoxhiOnnxTranslator` and `MoxhiConfig`, not in `MoxhiTokenizer`.

**Section sources**
- [MoxhiModelFiles.kt:10-60](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L10-L60)
- [MoxhiOnnxTranslator.kt:45-105](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L45-L105)
- [MoxhiOnnxTranslator.kt:220-255](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L220-L255)
- [MoxhiModelFiles.kt:170-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L170-L200)

## Dependency Analysis

```mermaid
classDiagram
    class MoxhiTokenizer {
        -Map~Pair,String,Int~ ranks
        -Map~Int,String~ idToToken
        -String unkToken
        +encode(text, addEos) List~Int~
        +decode(ids) String
        +fromTokenizerJson(json) MoxhiTokenizer
        -bpe(word) List~String~
        -byteToken(byte) String
        -byteValue(piece) Int?
        <<internal>>
    }

    class MoxhiConfig {
        +Int padId
        +Int bosId
        +Int eosId
        +Int decoderStartId
        +Int decoderLayers
        +Int decoderHeads
        +Int dModel
        +Int maxPositionEmbeddings
        +Int vocabSize
        +headDim Int
        +fromJson(json) MoxhiConfig
        <<internal>>
    }

    class MoxhiOnnxTranslator {
        -OrtSession encoder
        -OrtSession decoder
        -MoxhiTokenizer tokenizer
        -MoxhiConfig config
        -IntArray? keepIds
        +translate(text, context) String
        +run(sourceIds) List~Int~
        +boundToPositions(ids, max, eos) List~Int~
        +keepIdsFrom(json) IntArray
        +open(...) MoxhiOnnxTranslator
        <<internal>>
    }

    class MoxhiBeamSearch
    class MoxhiModelFiles {
        +filesFor(set) List~MoxhiModelFile~
        +encoderOf(set) MoxhiModelFile
        +decoderOf(set) MoxhiModelFile
        +configOf(set) MoxhiModelFile
        +tokenizerOf(set) MoxhiModelFile
        +trimMetaOf(set) MoxhiModelFile?
    }

    class MoxhiModelStore {
        +file(modelFile) File
        +isDownloaded(file) Boolean
        +downloadMissing(progress)
        +storedVersion(file) MoxhiDownloadedVersion?
        +needsDownload(file) Boolean
        <<internal>>
    }

    class MoxhiTranslationService {
        +openTranslator(set) MoxhiOnnxTranslator
        -heldTranslator
        -stores
        <<internal>>
    }

    MoxhiTokenizer --> MoxhiOnnxTranslator : "produces IDs consumed by"
    MoxhiConfig --> MoxhiOnnxTranslator : "provides dimensions"
    MoxhiModelFiles --> MoxhiModelStore : "declares downloadables"
    MoxhiModelStore --> MoxhiModelFiles : "queries roles"
    MoxhiTranslationService --> MoxhiModelStore : "reads tokenizer/config"
    MoxhiTranslationService --> MoxhiOnnxTranslator : "constructs"
    MoxhiOnnxTranslator --> MoxhiTokenizer : "encodes input"
    MoxhiOnnxTranslator --> MoxhiBeamSearch : "expands hypotheses"
```

**Diagram sources**
- [MoxhiTokenizer.kt:16-165](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L16-L165)
- [MoxhiConfig.kt:6-39](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiConfig.kt#L6-L39)
- [MoxhiOnnxTranslator.kt:40-363](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L40-L363)
- [MoxhiModelFiles.kt:1-216](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L1-L216)
- [MoxhiModelStore.kt:1-379](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L1-L379)
- [MoxhiTranslationService.kt:475-510](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L475-L510)

### Import and Call Relationship Notes

- `MoxhiTokenizer` imports `ByteArrayOutputStream`, `java.text.Normalizer`, `org.json.JSONArray`, and `org.json.JSONObject` — no Android APIs, making it trivially unit-testable with plain JUnit.
- `MoxhiTokenizer.fromTokenizerJson` is the only bridge from external JSON into the class; once constructed, the instance is pure and stateless apart from its lookup tables.
- `MoxhiModelFiles` references the `HACHIMI60` set's borrowed tokenizer through `pinned(MoxhiModelSet.MOXHI60, ...)` rather than `pinned(set, ...)`, which is the mechanism enabling the cross-repo tokenizer file resolution.
- `MoxhiModelStore.verify` and `MoxhiChecksumMismatch` sit between download and installation, ensuring the `tokenizer.json` read by `openTranslator` is exactly the pinned bytes.

**Section sources**
- [MoxhiTokenizer.kt:3-7](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L3-L7)
- [MoxhiModelFiles.kt:175-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelFiles.kt#L175-L200)
- [MoxhiModelStore.kt:330-345](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L330-L345)

## Performance Considerations

Several characteristics follow directly from the implementation:

- **BPE is O(n²) in the worst case** for a word of n symbols, because each pass scans all adjacent pairs to find the minimum rank. Real words are short, so this cost is negligible relative to ONNX inference.
- **Normalization and whitespace splitting dominate the hot path**, not the merge table lookup, since the vocabulary is consulted only once per atomic codepoint or byte token.
- **Decode allocates a `StringBuilder` plus a `ByteArrayOutputStream` per call.** Byte fragments are buffered until the next real token, so fragmentation is bounded by consecutive out-of-vocabulary runs.
- **Encoding is linear in the number of output pieces**, with the extra work being the `bpe` function's repeated scan. Because `bpe` returns early when only one symbol remains, short words avoid it.
- **Model-side performance depends on graph family**: merged graphs recompute the decoder from the start each step (no KV cache used), which the authors measured as cheap compared to the encoder for these small models. Split graphs avoid cache branches entirely, trading a smaller logit space for a direct row-per-input-token output shape.
- **The beam search loop caps at `maxNewTokens` (default 128) and stops immediately on the first finished hypothesis in greedy mode**, preventing runaway generation on repeat tails.

The trade-off documented in `docs/fork/moxhimt.md` is relevant: enabling the "translate with the text before" context window roughly doubles sentence latency and causes some sentences to fall outside the model's window, triggering a re-translate pass. The `moxhi-run` logcat tag records per-sentence timing, source length, context usage, and RSS, allowing operators to measure this empirically across the four model families.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

Common tokenizer-level issues and their origins:

| Symptom | Likely cause | Where it originates |
|---|---|---|
| `IllegalArgumentException: tokenizer.json has no </s>` | The file does not match the expected schema; no end marker in vocab | `fromTokenizerJson` after reading `vocab` |
| `IllegalArgumentException: tokenizer.json has no <unk>` | `unk_token` field names an id absent from `vocab` | `fromTokenizerJson` after looking up `unkId` |
| Rare CJK renders as blank | `byteFallback` was disabled, so unknown codes become `unkToken` which decodes to U+FFFD | `bpe` when `byteFallback = false`, `decode` branch for `unkToken` |
| Decoded output starts with an extra space | Metaspace at the very first token boundary leaves a leading space | `decode` calling `removePrefix(" ")` |
| Output truncates mid-word near 512 | Input exceeded `maxPositionEmbeddings`; cut keeps subject, drops echo | `boundToPositions` taking `maxPositions - 1` |
| Output misses expected suffix with context enabled | Context split miscounted; `MoxhiContext.tail` refused the join | Context refusal path falls back to single-sentence decode |
| `"Bad merge entry in tokenizer.json"` | Merge entry is neither a two-element array nor a two-token string | `fromTokenizerJson` merge parsing |
| `MoxhiChecksumMismatch` on install | `tokenizer.json` bytes differ from pinned SHA/size | `verify` in `MoxhiModelStore` |

Diagnosis tips:

- Compare the actual `tokenizer.json` structure against the schema assumed by `fromTokenizerJson`: a top-level `model` object with `vocab`, `merges`, and optionally `unk_token` and `byte_fallback`.
- Validate that `</s>` and `unk_token` resolve to ids present in `vocab`; missing entries abort construction rather than failing silently.
- Use the unit test patterns — a small hand-built vocabulary with known IDS and merges — to isolate whether a mismatch comes from merges, fallback, or EOS placement.
- Check the `moxhi-run` log lines (tagged `moxhi-run`) for per-sentence `src=`, `ctx=`, and `joint=` fields to determine whether a sentence took the context route or fell back to solo decoding.
- Confirm that `keep_ids` from `trim_meta.json` contains `config.eosId`; `MoxhiOnnxTranslator.outputEosId` derives the eos column index via `indexOf` and fails loudly if absent.

**Section sources**
- [MoxhiTokenizer.kt:115-160](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L115-L160)
- [MoxhiModelStore.kt:330-345](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L330-L345)
- [MoxhiOnnxTranslator.kt:88-105](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L88-L105)
- [MoxhiOnnxTranslator.kt:138-155](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L138-L155)

## Conclusion

`MoxhiTokenizer` is a compact but complete implementation of the bidirectional conversion contract that every MoxhiMT model depends on. Its design cleanly separates representation concerns (tokens and byte escape fragments) from inference policy (position limits, context windows, cache strategy), which is why the same class works unchanged across the merged-graph families (`MOXHI60`, `MOXHI30`, `HACHIMI30`) and the split-graph QT family (`HACHIMI60`). The five-stage encode pipeline — NFKC normalization, whitespace splitting with metaspace prepending, greedy BPE over the ranked merge table, out-of-vocabulary fallback, and EOS appending — is mirrored by a decode path that respects `</s>` boundaries, drops padding markers, reassembles escaped bytes into UTF-8, and normalizes the leading metaspace artifact. Loading of `config.json` and `tokenizer.json` through `MoxhiConfig` and `fromTokenizerJson`, together with the cross-repo tokenizer resolution for `HACHIMI60` and the `trim_meta.json` lookup table, ensures each model family is instantiated from pinned, verified assets. The documented round-trip agreement with the author's reference tokenizer on real mixed-language sentences, reinforced by targeted unit tests, provides confidence that the implementation faithfully reproduces the canonical behavior expected by consumers such as `MoxhiOnnxTranslator` and `MoxhiTranslationService`.

[No sources needed since this section summarizes without analyzing specific files]